import io
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from fastapi.testclient import TestClient
from PIL import Image
from pypdf import PdfWriter

import app as defterdar_app
import pdf_parser
import storage
from pdf_parser import parse_receipt_or_statement_text


class ParsePdfUploadValidationTests(unittest.TestCase):
    def setUp(self):
        self.tmp_dir = Path(tempfile.mkdtemp(prefix="defterdar_upload_test_"))
        self.uploads_dir = self.tmp_dir / "uploads"
        self.uploads_dir.mkdir()
        self.uploads_patcher = patch.object(defterdar_app, "UPLOADS_DIR", self.uploads_dir)
        self.ledger_patcher = patch.object(
            defterdar_app, "load_ledger", return_value={"settings": {}}
        )
        self.uploads_patcher.start()
        self.ledger_patcher.start()
        self.original_overrides = defterdar_app.app.dependency_overrides.copy()
        defterdar_app.app.dependency_overrides[defterdar_app.get_current_user_id] = (
            lambda: "user_1"
        )
        self.client = TestClient(defterdar_app.app)

    def tearDown(self):
        self.client.close()
        defterdar_app.app.dependency_overrides.clear()
        defterdar_app.app.dependency_overrides.update(self.original_overrides)
        self.ledger_patcher.stop()
        self.uploads_patcher.stop()
        for path in self.tmp_dir.iterdir():
            if path.is_dir():
                import shutil

                shutil.rmtree(path)
            else:
                path.unlink()
        self.tmp_dir.rmdir()

    @staticmethod
    def _png(size=(2, 2)):
        output = io.BytesIO()
        Image.new("RGB", size).save(output, format="PNG")
        return output.getvalue()

    @staticmethod
    def _pdf(page_count):
        writer = PdfWriter()
        for _ in range(page_count):
            writer.add_blank_page(width=72, height=72)
        output = io.BytesIO()
        writer.write(output)
        return output.getvalue()

    def _upload(self, filename, content):
        return self.client.post(
            "/api/parse-pdf",
            files={"file": (filename, content)},
        )

    def test_unsupported_extension_is_rejected_without_saving(self):
        response = self._upload("receipt.txt", b"receipt text")
        self.assertEqual(response.status_code, 415)
        self.assertEqual(list(self.uploads_dir.iterdir()), [])

    def test_upload_over_byte_limit_is_rejected_without_saving(self):
        with patch.object(defterdar_app, "MAX_UPLOAD_BYTES", 8):
            response = self._upload("receipt.png", self._png())
        self.assertEqual(response.status_code, 413)
        self.assertEqual(list(self.uploads_dir.iterdir()), [])

    def test_pdf_over_page_limit_is_rejected_without_saving(self):
        with patch.object(pdf_parser, "MAX_PDF_PAGES", 1):
            response = self._upload("receipt.pdf", self._pdf(2))
        self.assertEqual(response.status_code, 413)
        self.assertEqual(list(self.uploads_dir.iterdir()), [])

    def test_image_over_pixel_limit_is_rejected_without_saving(self):
        with patch.object(pdf_parser, "MAX_IMAGE_PIXELS", 4):
            response = self._upload("receipt.png", self._png((3, 2)))
        self.assertEqual(response.status_code, 413)
        self.assertEqual(list(self.uploads_dir.iterdir()), [])

    @staticmethod
    def _mpo(size=(4, 4)):
        output = io.BytesIO()
        first = Image.new("RGB", size, "white")
        second = Image.new("RGB", size, "black")
        first.save(output, format="MPO", save_all=True, append_images=[second])
        return output.getvalue()

    def test_mpo_camera_jpeg_is_accepted_for_jpeg_extensions(self):
        content = self._mpo()
        with Image.open(io.BytesIO(content)) as probe:
            self.assertEqual(probe.format, "MPO")
        for extension in ("jpg", "jpeg"):
            with self.subTest(extension=extension):
                pdf_parser.validate_uploaded_content(f".{extension}", content)

    def test_mpo_upload_is_not_rejected_with_415(self):
        with patch.object(
            defterdar_app, "extract_text_from_image", return_value="MIGROS\nTOPLAM 10,00"
        ):
            response = self._upload("receipt.jpg", self._mpo())
        self.assertNotEqual(response.status_code, 415)

    def test_mpo_content_is_still_rejected_for_png_extension(self):
        response = self._upload("receipt.png", self._mpo())
        self.assertEqual(response.status_code, 415)
        self.assertEqual(list(self.uploads_dir.iterdir()), [])

    def test_mpo_over_pixel_limit_is_rejected_without_saving(self):
        with patch.object(pdf_parser, "MAX_IMAGE_PIXELS", 16):
            response = self._upload("receipt.jpg", self._mpo((4, 4)))
        self.assertEqual(response.status_code, 413)
        self.assertEqual(list(self.uploads_dir.iterdir()), [])

    def test_extension_and_file_signature_must_match(self):
        response = self._upload("receipt.png", b"%PDF-1.7")
        self.assertEqual(response.status_code, 415)
        self.assertEqual(list(self.uploads_dir.iterdir()), [])

    def test_parse_failure_does_not_leave_uploaded_file(self):
        with patch.object(defterdar_app, "extract_text_from_image", return_value=""):
            response = self._upload("receipt.png", self._png())
        self.assertEqual(response.status_code, 400)
        self.assertEqual(list(self.uploads_dir.iterdir()), [])


class OcrResizeBoundTests(unittest.TestCase):
    @staticmethod
    def _png_bytes(size):
        output = io.BytesIO()
        Image.new("RGB", size, "white").save(output, format="PNG")
        return output.getvalue()

    def _ocr_input_sizes(self, size):
        seen = []

        def fake_ocr(image, *args, **kwargs):
            seen.append(image.size)
            return ""

        with patch.object(pdf_parser.pytesseract, "image_to_string", side_effect=fake_ocr):
            pdf_parser.extract_text_from_image(
                self._png_bytes(size), auto_crop=False, auto_rotate=False
            )
        return seen

    def test_elongated_image_resize_stays_within_output_budget(self):
        sizes = self._ocr_input_sizes((1, 1000))
        self.assertTrue(sizes)
        for width, height in sizes:
            self.assertLessEqual(width * height, pdf_parser.MAX_OCR_OUTPUT_PIXELS)

    def test_resize_scale_is_not_reduced_within_budget(self):
        scale = pdf_parser._bounded_resize_scale(1000, 2000, 1.2)
        self.assertEqual(scale, 1.2)

    def test_resize_scale_is_reduced_to_fit_budget(self):
        scale = pdf_parser._bounded_resize_scale(1, 1000, 1200.0)
        self.assertLessEqual(1 * 1000 * scale * scale, pdf_parser.MAX_OCR_OUTPUT_PIXELS * 1.0001)
        self.assertLess(scale, 1200.0)

    def test_normal_receipt_is_still_resized_to_target_short_edge(self):
        sizes = self._ocr_input_sizes((600, 1500))
        self.assertEqual(sizes[0][0], 1200)


class TestReceiptOcrParser(unittest.TestCase):
    def test_weighted_produce_discount_and_bag_lines(self):
        sample = """
        BİM BİRLEŞİK MAĞAZALAR A.Ş.
        TARİH: 02.12.2026
        0,750 KG X 49,90 TL
        DOMATES MANAV %01 *37,43
        SÜT 1L %01 *32,50
        KAMPANYA İNDİRİMİ %01 -5,00
        2 ADET X 0,50 TL
        ALIŞVERİŞ POŞETİ %20 *1,00
        TOPKDV *2,10
        TOPLAM *65,93
        TEMASSIZ KART *65,93
        """
        res = parse_receipt_or_statement_text(sample)
        self.assertEqual(res["date"], "2026-12-02")
        self.assertEqual(res["merchant_tag"], "#BİM")
        self.assertEqual(res["item_count"], 4)
        self.assertEqual(res["bag_count"], 2)
        self.assertAlmostEqual(res["total_amount"], 65.93, places=2)
        # Discount item must be negative
        disc = [i for i in res["items"] if "KAMPANYA" in i["item_name"].upper()][0]
        self.assertEqual(disc["total_price"], -5.0)
        # Weighted item must carry 0.75 kg quantity
        tom = [i for i in res["items"] if "DOMATES" in i["item_name"].upper()][0]
        self.assertAlmostEqual(tom["quantity"], 0.75, places=2)

    def test_fuel_receipt_invalid_date_and_unit_price_line_filtered(self):
        sample_bogus_date = """
        KOÇLAR PETROL ÜRÜNLERİ SANAYİ
        03-17-0096 15:13
        16,310 LI X 45,99
        | OTO L.PG “420 *750,00
        TOPLAM *750,00
        K.KARTI/B.KARTI *750,00
        """
        res1 = parse_receipt_or_statement_text(sample_bogus_date, default_date="2026-12-03")
        self.assertEqual(res1["date"], "2026-12-03")
        self.assertEqual(res1["item_count"], 1)
        self.assertAlmostEqual(res1["items"][0]["total_price"], 750.0, places=2)
        self.assertAlmostEqual(res1["items"][0]["quantity"], 16.31, places=2)
        self.assertAlmostEqual(res1["items"][0]["unit_price"], 45.99, places=2)

        sample_future_year_and_misread_star = """
        Nİ yü
        KOÇLAR PETROL ÜRÜNLERİ SANAYI VE
        03-12-2096 15:15
        16,310 LI X 45,99
        OTO LPG O 4750,00
        TOPKDV *125,08 |
        TOPLAM */50,00
        K.KARTI/B.KARTI *750,00 |
        """
        res2 = parse_receipt_or_statement_text(sample_future_year_and_misread_star, default_date="2026-12-06")
        self.assertEqual(res2["date"], "2026-12-06")
        self.assertEqual(res2["merchant"], "Koçlar Petrol")
        self.assertEqual(res2["item_count"], 1)
        self.assertAlmostEqual(res2["items"][0]["total_price"], 750.0, places=2)

    def test_credit_card_line_with_turkish_capital_i_is_ignored(self):
        sample = """
        TARİH: 16.11.2026
        GOFRET %01 *70,00
        KREDİ KARTI Şİ *70,00
        """
        res = parse_receipt_or_statement_text(sample)
        self.assertEqual(res["item_count"], 1)
        self.assertAlmostEqual(res["total_amount"], 70.0, places=2)

    def test_bulk_receipt_accepts_manual_item_without_date_or_merchant(self):
        with tempfile.TemporaryDirectory() as tmp:
            tmp_dir = Path(tmp)
            with patch.object(storage, "DATA_FILE", tmp_dir / "defterdar.json"), patch.object(
                storage, "BACKUPS_DIR", tmp_dir / "backups"
            ), patch.object(storage, "CLOSINGS_DIR", tmp_dir / "closings"):
                payload = defterdar_app.BulkReceiptCreate(
                    date="2026-12-06",
                    merchant="Örnek Akaryakıt",
                    payment_method="Kredi Kartı",
                    items=[
                        defterdar_app.BulkReceiptItemCreate(
                            item_name="Cam Suyu",
                            category="",
                            quantity=1,
                            unit_price=120.0,
                            total_price=120.0,
                            expense_scope="sahsi",
                        )
                    ],
                )
                out = defterdar_app.add_bulk_receipt(payload, user_id="user_1")
                self.assertEqual(out["status"], "ok")
                self.assertEqual(out["items_added"], 1)
                ledger = storage.load_ledger()
                self.assertEqual(len(ledger["expenses"]), 1)
                self.assertEqual(ledger["expenses"][0]["date"], "2026-12-06")
                self.assertEqual(ledger["expenses"][0]["merchant"], "Örnek Akaryakıt")
                self.assertEqual(ledger["expenses"][0]["category"], "Diğer")

    def test_a101_tax_suffix_cleanup_and_credit_card_footer_stop(self):
        sample = """
        A101 YENİ MAGAZACILIK A.Ş
        TARİH 06.12.2026
        5 X 13,00
        EKMEK *01 *65,00
        KETÇAPTAT25OGÇOKÇA *01 *32,50
        KREDİ KARTI *97,50
        """
        res = parse_receipt_or_statement_text(sample)
        self.assertEqual(res["merchant"], "A101")
        self.assertEqual(res["item_count"], 2)
        self.assertAlmostEqual(res["total_amount"], 97.5, places=2)
        self.assertAlmostEqual(res["declared_total"], 97.5, places=2)
        self.assertEqual([i["item_name"] for i in res["items"]], ["EKMEK", "KETÇAPTAT25OGÇOKÇA"])

    def test_bim_footer_stops_before_kdv_table_and_payment_noise(self):
        sample1 = """
        BİRLEŞİK MAĞAZALAR A.Ş.
        20.11.2026 19:36
        SEKER BADEMDRAJE #1. *9,00
        TKOL SURPYUNRT #1, *47,50
        SAKIZ SLUFALIN *44,00
        TOPLA KÖY 9.63
        ödenecek KDV Dahil Tutar "249.50
        ir "240.00
        """
        res1 = parse_receipt_or_statement_text(sample1)
        names1 = [i["item_name"] for i in res1["items"]]
        self.assertNotIn("TOPLA KÖY", names1)
        self.assertNotIn("ir", names1)
        self.assertAlmostEqual(res1["declared_total"], 249.5, places=2)

        sample2 = """
        BİRLEŞİK HABAZALAR A.Ş.
        06.11.2026
        RL 9KG DOST Kİ, x199.00
        NANE a 100 #1, *149.00
        SÜT 11 D0S eh, *41.90
        Ödenecek KOV Dahil Tutar “611,90
        ir “611,50
        KDV MATRAR KDV TUTAR KDV DAHIL
        tl, 604, 46 6,04 o “610.90
        2) 08) "0,17 1.00
        """
        res2 = parse_receipt_or_statement_text(sample2)
        self.assertEqual(res2["merchant"], "BİM")
        self.assertEqual(res2["item_count"], 3)
        self.assertAlmostEqual(res2["declared_total"], 611.9, places=2)
        names2 = [i["item_name"] for i in res2["items"]]
        self.assertFalse(any("ir" == n or "604" in n for n in names2))

    def test_koclar_petrol_broken_item_falls_back_to_card_total(self):
        sample = """
        KOÇLAR PATROL ÜRÜNLERİ SANAYİ VE
        03-12-2026 15:13
        16,310 LI X 415,99
        | OTO I.PG “20 */00,00
        TOPKDV x125,08
        TOPLAM */50,00
        K.KARTI7/B. KARTI *750,00
        """
        res = parse_receipt_or_statement_text(sample)
        self.assertEqual(res["merchant"], "Koçlar Petrol")
        self.assertEqual(res["item_count"], 1)
        self.assertAlmostEqual(res["total_amount"], 750.0, places=2)
        self.assertAlmostEqual(res["declared_total"], 750.0, places=2)

    def test_a101_guillemet_bag_price_parsed(self):
        sample = """
        FaturaRdres https://fatura,.al01.com.tr
        TARİH 22.11.2026
        ALIŞVERİŞ POŞETİ 420 «1,00
        COLGATE *01 *93,00
        KREDİ KARTI *94,00
        """
        res = parse_receipt_or_statement_text(sample)
        self.assertEqual(res["merchant"], "A101")
        self.assertEqual(res["bag_count"], 1)
        self.assertEqual(res["item_count"], 2)
        self.assertAlmostEqual(res["total_amount"], 94.0, places=2)

    def test_future_year_2036_and_next_year_rejected_with_warning(self):
        sample_2036 = """
        BİM BİRLEŞİK MAĞAZALAR A.Ş.
        TARİH: 02.12.2036
        SÜT 1L %01 *32,50
        TOPLAM *32,50
        """
        res = parse_receipt_or_statement_text(sample_2036, default_date="2026-12-13")
        self.assertEqual(res["date"], "2026-12-13")
        self.assertFalse(res["date_detected"])
        self.assertTrue(res["date_uncertain"])
        self.assertTrue(any("tarih" in w.lower() for w in res["warnings"]))

        sample_next_year = """
        BİM BİRLEŞİK MAĞAZALAR A.Ş.
        TARİH: 15.01.2027
        EKMEK %01 *15,00
        TOPLAM *15,00
        """
        res_next = parse_receipt_or_statement_text(sample_next_year, default_date="2026-12-13")
        self.assertEqual(res_next["date"], "2026-12-13")
        self.assertFalse(res_next["date_detected"])
        self.assertTrue(res_next["date_uncertain"])

    def test_address_line_and_garbage_headers_not_selected_as_merchant(self):
        sample_addr_only = """
        Örnek Mh,
        Çınar Cad. No:12
        TARİH: 10.12.2026
        SÜT 1L %01 *35,00
        TOPLAM *35,00
        """
        res_addr = parse_receipt_or_statement_text(sample_addr_only, default_date="2026-12-13")
        self.assertEqual(res_addr["merchant"], "Genel Harcama / Fiş")
        self.assertTrue(res_addr["merchant_uncertain"])
        self.assertNotIn("Örnek", res_addr["merchant"])

        sample_garbage_headers = """
        OMRE p (c) ei
        asi
        Örnek Mh,
        EGE FIRIN VE PASTANE
        TARİH: 10.12.2026
        EKMEK %01 *20,00
        TOPLAM *20,00
        """
        res_hdr = parse_receipt_or_statement_text(sample_garbage_headers, default_date="2026-12-13")
        self.assertEqual(res_hdr["merchant"], "EGE FIRIN VE PASTANE")
        self.assertFalse(res_hdr["merchant_uncertain"])

        sample_only_garbage_headers = """
        OMRE p (c) ei
        asi
        TARİH: 10.12.2026
        EKMEK %01 *20,00
        TOPLAM *20,00
        """
        res_only_garbage = parse_receipt_or_statement_text(sample_only_garbage_headers, default_date="2026-12-13")
        self.assertEqual(res_only_garbage["merchant"], "Genel Harcama / Fiş")
        self.assertTrue(res_only_garbage["merchant_uncertain"])

    def test_noisy_item_lines_cleaned_and_garbage_items_filtered(self):
        sample = """
        Örnek Mh,
        TARİH: 10.12.2026
        COLGATERSIZBSUS00. | ao (c) *93,00
        MBIR KSEL3XS 800 401 O, *45,00
        OMRE p (c) ei *12,50
        asi *15,00
        SÜT 1L 401 O, *32,50
        TOPLAM *170,50
        """
        res = parse_receipt_or_statement_text(sample, default_date="2026-12-13")
        names = [i["item_name"] for i in res["items"]]
        self.assertEqual(names, ["COLGATERSIZBSUS00", "MBIR KSEL3XS 800", "SÜT 1L"])
        self.assertNotIn("OMRE p (c) ei", names)
        self.assertNotIn("asi", names)
        # Noisy mashed product names should be flagged for user review
        by_name = {i["item_name"]: i for i in res["items"]}
        self.assertTrue(by_name["COLGATERSIZBSUS00"]["ocr_needs_review"])
        self.assertTrue(by_name["MBIR KSEL3XS 800"]["ocr_needs_review"])
        self.assertFalse(by_name["SÜT 1L"]["ocr_needs_review"])
        self.assertTrue(any("bulanık" in w.lower() for w in res["warnings"]))

    def test_bulk_receipt_rejects_future_year_2036(self):
        from fastapi import HTTPException

        with tempfile.TemporaryDirectory() as tmp:
            tmp_dir = Path(tmp)
            with patch.object(storage, "DATA_FILE", tmp_dir / "defterdar.json"), patch.object(
                storage, "BACKUPS_DIR", tmp_dir / "backups"
            ), patch.object(storage, "CLOSINGS_DIR", tmp_dir / "closings"):
                payload = defterdar_app.BulkReceiptCreate(
                    date="2036-12-02",
                    merchant="BİM",
                    payment_method="Kredi Kartı",
                    items=[
                        defterdar_app.BulkReceiptItemCreate(
                            item_name="SÜT 1L",
                            category="Market",
                            quantity=1,
                            unit_price=32.5,
                            total_price=32.5,
                            expense_scope="ortak",
                        )
                    ],
                )
                with self.assertRaises(HTTPException) as ctx:
                    defterdar_app.add_bulk_receipt(payload, user_id="user_1")
                self.assertEqual(ctx.exception.status_code, 422)

    def test_illumination_normalization_handles_shadowed_image(self):
        from PIL import Image
        from pdf_parser import _normalize_receipt_illumination

        # Create a small synthetic grayscale image with a shadow gradient and dark text stripe
        img = Image.new("L", (120, 80))
        px = img.load()
        for y in range(80):
            for x in range(120):
                bg = 120 + int((x / 120) * 120)
                px[x, y] = 30 if (30 <= y <= 36 and 20 <= x <= 100) else bg
        norm = _normalize_receipt_illumination(img)
        self.assertEqual(norm.size, img.size)
        # Text stripe should remain significantly darker than background after shadow removal
        self.assertLess(norm.getpixel((60, 33)), norm.getpixel((60, 10)))

    def test_product_names_containing_address_words_are_not_dropped(self):
        sample = """
        BİM BİRLEŞİK MAĞAZALAR A.Ş.
        TARİH: 10.12.2026
        KİT KAT ÇİKOLATA %01 *20,00
        BLOK ÇİKOLATA %01 *20,00
        SAAT PİLİ %01 *20,00
        NO 5 FİLTRE KAHVE %01 *20,00
        KASA DOMATES %01 *20,00
        TEL ŞEHRİYE %01 *20,00
        ÜÇLÜ FİŞ PRİZ %20 *20,00
        TOPLAM *140,00
        """
        res = parse_receipt_or_statement_text(sample, default_date="2026-12-13")
        names = [i["item_name"] for i in res["items"]]
        self.assertEqual(
            names,
            [
                "KİT KAT ÇİKOLATA",
                "BLOK ÇİKOLATA",
                "SAAT PİLİ",
                "NO 5 FİLTRE KAHVE",
                "KASA DOMATES",
                "TEL ŞEHRİYE",
                "ÜÇLÜ FİŞ PRİZ",
            ],
        )
        self.assertAlmostEqual(res["total_amount"], 140.0, places=2)
        self.assertTrue(all(not i.get("ocr_needs_review") for i in res["items"]))

    def test_suspicious_priced_line_flagged_for_review_not_silently_dropped(self):
        sample = """
        ÖRNEK MARKET
        TARİH: 10.12.2026
        VERGİ DAİRESİ 123,00
        ÖRNEK MH. ÇINAR CAD. NO:12 *10,00
        APT AİDAT *100,00
        SÜT 1L %01 *35,00
        TOPLAM *135,00
        """
        res = parse_receipt_or_statement_text(sample, default_date="2026-12-13")
        by_name = {i["item_name"]: i for i in res["items"]}
        self.assertIn("SÜT 1L", by_name)
        self.assertIn("APT AİDAT", by_name)
        self.assertTrue(by_name["APT AİDAT"]["ocr_needs_review"])
        self.assertFalse(by_name["SÜT 1L"]["ocr_needs_review"])
        self.assertFalse(any("VERGİ" in n or "ÇINAR CAD" in n for n in by_name))
        self.assertTrue(any("kontrol edin" in w.lower() for w in res["warnings"]))

    def test_item_name_cleanup_preserves_real_numbers_and_suffixes(self):
        sample = """
        ÖRNEK MARKET
        TARİH: 10.12.2026
        500 GR PEYNİR %01 *120,00
        3 LÜ ÇORAP %20 *75,00
        PEYNİR 420 %01 *89,00
        KAHVE K10 %01 *95,00
        YUMURTA (L) %01 *90,00
        KAHVE TİP I %01 *50,00
        TOPLAM *519,00
        """
        res = parse_receipt_or_statement_text(sample, default_date="2026-12-13")
        names = [i["item_name"] for i in res["items"]]
        self.assertEqual(
            names,
            [
                "500 GR PEYNİR",
                "3 LÜ ÇORAP",
                "PEYNİR 420",
                "KAHVE K10",
                "YUMURTA (L)",
                "KAHVE TİP I",
            ],
        )

    def test_real_merchant_names_with_common_words_or_digits_not_rejected(self):
        for merchant in ("BULVAR PASTANE", "CADDE KAFE", "SAAT DÜNYASI", "365 MARKET", "KFC"):
            sample = f"""
            {merchant}
            TARİH: 10.12.2026
            EKMEK %01 *20,00
            TOPLAM *20,00
            """
            res = parse_receipt_or_statement_text(sample, default_date="2026-12-13")
            self.assertEqual(res["merchant"], merchant)
            self.assertFalse(res["merchant_uncertain"])


if __name__ == "__main__":
    unittest.main()
