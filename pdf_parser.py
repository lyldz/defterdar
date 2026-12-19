import io
import re
import warnings
from datetime import date, datetime, timedelta
from typing import Any, Dict, List, Optional

from rules import (
    KNOWN_MERCHANTS,
    detect_category,
    enforce_bill_and_special_rules,
    normalize_merchant_tag,
)

try:
    import pdfplumber
except ImportError:
    pdfplumber = None

try:
    from pypdf import PdfReader
except ImportError:
    PdfReader = None

try:
    from PIL import Image, ImageEnhance, ImageFilter, ImageOps
    import pytesseract
except ImportError:
    Image = None
    ImageEnhance = None
    ImageFilter = None
    ImageOps = None
    pytesseract = None


MAX_UPLOAD_BYTES = 20 * 1024 * 1024
MAX_PDF_PAGES = 50
MAX_IMAGE_PIXELS = 40_000_000
MAX_OCR_OUTPUT_PIXELS = 20_000_000


class UploadValidationError(ValueError):
    pass


class UploadLimitExceededError(UploadValidationError):
    pass


def validate_uploaded_content(extension: str, content: bytes) -> None:
    if extension == ".pdf":
        if b"%PDF-" not in content[:1024] or PdfReader is None:
            raise UploadValidationError("Geçersiz PDF dosyası.")
        try:
            page_count = len(PdfReader(io.BytesIO(content)).pages)
        except Exception as exc:
            raise UploadValidationError("Geçersiz PDF dosyası.") from exc
        if page_count > MAX_PDF_PAGES:
            raise UploadLimitExceededError("PDF sayfa sınırını aşıyor.")
        return

    # Camera JPEGs carrying multiple MPF images are opened by Pillow as "MPO".
    expected_formats = {
        ".jpg": {"JPEG", "MPO"},
        ".jpeg": {"JPEG", "MPO"},
        ".png": {"PNG"},
        ".webp": {"WEBP"},
        ".bmp": {"BMP"},
    }
    expected_format = expected_formats.get(extension)
    if expected_format is None or Image is None:
        raise UploadValidationError("Desteklenmeyen dosya türü.")

    try:
        with warnings.catch_warnings():
            warnings.simplefilter("error", Image.DecompressionBombWarning)
            with Image.open(io.BytesIO(content)) as image:
                if image.format not in expected_format:
                    raise UploadValidationError("Dosya içeriği uzantısıyla eşleşmiyor.")
                pixel_count = image.width * image.height * getattr(image, "n_frames", 1)
                if pixel_count > MAX_IMAGE_PIXELS:
                    raise UploadLimitExceededError("Görsel piksel sınırını aşıyor.")
                image.verify()
    except UploadValidationError:
        raise
    except (Image.DecompressionBombError, Image.DecompressionBombWarning) as exc:
        raise UploadLimitExceededError("Görsel piksel sınırını aşıyor.") from exc
    except Exception as exc:
        raise UploadValidationError("Geçersiz görsel dosyası.") from exc



def _tr_lower(text: str) -> str:
    """Turkish-aware lowercase conversion that avoids dotted-I combining marks."""
    return text.replace("İ", "i").replace("I", "i").replace("ı", "i").lower().replace("\u0307", "")


def _ascii_fold_tr(text: str) -> str:
    """Folds Turkish diacritics to ASCII after Turkish lowercasing for tolerant OCR matching."""
    return _tr_lower(text).translate(str.maketrans("çğöşü", "cgosu"))


def _parse_iso_date_safe(raw: str) -> Optional[date]:
    try:
        return datetime.strptime((raw or "").strip(), "%Y-%m-%d").date()
    except ValueError:
        return None


def _validate_receipt_date(
    y_s: str,
    m_s: str,
    d_s: str,
    ref_year: Optional[int] = None,
    ref_date: Optional[date] = None,
) -> Optional[str]:
    """Validates calendar date and rejects future or implausibly old OCR dates."""
    try:
        y, m, d = int(y_s), int(m_s), int(d_s)
        dt = date(y, m, d)
    except ValueError:
        return None
    today = ref_date or (date(ref_year, 12, 31) if ref_year else datetime.now().date())
    # A receipt cannot be from the future (allow +1 day for timezone offset) or older than 5 years.
    if dt > today + timedelta(days=1):
        return None
    if y < today.year - 5:
        return None
    return dt.strftime("%Y-%m-%d")


def parse_turkish_number(raw: str) -> float:
    """Parses Turkish formatted currency strings like '1.250,75', '0,25', '*25,50'."""
    cleaned = raw.strip().replace("*", "").replace("TL", "").replace("₺", "").strip()
    cleaned = re.sub(r"[^\d,.-]", "", cleaned)
    if not cleaned:
        return 0.0

    if "," in cleaned and "." in cleaned:
        if cleaned.rfind(",") > cleaned.rfind("."):
            cleaned = cleaned.replace(".", "").replace(",", ".")
        else:
            cleaned = cleaned.replace(",", "")
    elif "," in cleaned:
        cleaned = cleaned.replace(",", ".")

    try:
        return round(float(cleaned), 2)
    except ValueError:
        return 0.0


def extract_text_from_pdf(pdf_bytes: bytes) -> str:
    """Extracts raw text from PDF bytes using pdfplumber or pypdf."""
    text_pages: List[str] = []

    if pdfplumber is not None:
        try:
            with pdfplumber.open(io.BytesIO(pdf_bytes)) as pdf:
                for page in pdf.pages:
                    page_text = page.extract_text(layout=True) or page.extract_text() or ""
                    if page_text.strip():
                        text_pages.append(page_text)
        except Exception:
            pass

    if not text_pages and PdfReader is not None:
        try:
            reader = PdfReader(io.BytesIO(pdf_bytes))
            for page in reader.pages:
                page_text = page.extract_text() or ""
                if page_text.strip():
                    text_pages.append(page_text)
        except Exception:
            pass

    return "\n".join(text_pages)


def _score_ocr_receipt_text(text: str) -> int:
    """Scores OCR text by how many receipt markers and price patterns it contains."""
    if not text:
        return 0
    upper = text.upper()
    score = 0
    markers = [
        "TOPLAM", "TOPKDV", "KDV", "TARİH", "TARIH", "SAAT", "FİŞ", "FIS",
        "A101", "BİM", "BIM", "ŞOK", "SOK", "MİGROS", "MIGROS", "POŞET", "POSET",
        "KREDİ", "KREDI", "FATURA", "E-ARŞİV", "TUTAR", "SATIŞ"
    ]
    for m in markers:
        if m in upper:
            score += 15
    # Count price-like matches (*99,00 or %01 or %20) and valid-looking dates
    score += len(re.findall(r"%\d{2}", text)) * 20
    score += len(re.findall(r"\*\d+[.,]\d{2}", text)) * 25
    score += len(re.findall(r"\b\d+[.,]\d{2}\b", text)) * 5
    score += len(re.findall(r"\b\d{2}[./-]\d{2}[./-]20\d{2}\b", text)) * 12
    return score


def _normalize_receipt_illumination(gray: Any) -> Any:
    """Removes uneven camera shadows from thermal receipt photos using blurred background division."""
    if Image is None or ImageFilter is None or ImageOps is None:
        return gray
    bg = gray.filter(ImageFilter.GaussianBlur(radius=25))
    g_bytes = gray.tobytes()
    b_bytes = bg.tobytes()
    out = bytes(
        255 if g >= b else (g * 255) // (b if b > 0 else 1)
        for g, b in zip(g_bytes, b_bytes)
    )
    norm = Image.frombytes("L", gray.size, out)
    norm = ImageOps.autocontrast(norm, cutoff=1)
    if ImageEnhance is not None:
        norm = ImageEnhance.Contrast(norm).enhance(1.35)
    return norm


def _auto_crop_receipt_paper(img: Any) -> Any:
    """Crops out colored/textured table or towel backgrounds around white receipt paper."""
    try:
        rgb = img.convert("RGB")
        small = rgb.resize((300, 400))
        pixels = small.load()
        xs, ys = [], []
        for y in range(400):
            for x in range(300):
                r, g, b = pixels[x, y]
                if r > 130 and g > 130 and b > 130 and (max(r, g, b) - min(r, g, b)) < 38:
                    xs.append(x)
                    ys.append(y)
        if len(xs) > 500:
            xs.sort()
            ys.sort()
            x0 = max(0, int((xs[int(len(xs) * 0.03)] / 300) * img.width) - 35)
            x1 = min(img.width, int((xs[int(len(xs) * 0.97)] / 300) * img.width) + 35)
            y0 = max(0, int((ys[int(len(ys) * 0.02)] / 400) * img.height) - 35)
            y1 = min(img.height, int((ys[int(len(ys) * 0.98)] / 400) * img.height) + 35)
            if (x1 - x0) > img.width * 0.25 and (y1 - y0) > img.height * 0.25:
                return img.crop((x0, y0, x1, y1))
    except Exception:
        pass
    return img


def _bounded_resize_scale(width: int, height: int, scale: float) -> float:
    """Limit the OCR resize scale so the output never exceeds MAX_OCR_OUTPUT_PIXELS.

    Scaling by short edge lets a very elongated image (e.g. 1x1000) grow far
    beyond the upload pixel limit, so the scale is reduced to fit the budget.
    """
    output_pixels = width * height * scale * scale
    if output_pixels > MAX_OCR_OUTPUT_PIXELS:
        scale *= (MAX_OCR_OUTPUT_PIXELS / output_pixels) ** 0.5
    return scale


def extract_text_from_image(
    image_bytes: bytes,
    auto_crop: bool = True,
    auto_rotate: bool = True,
    target_short_edge: int = 1200,
) -> str:
    """
    Extracts text from a receipt or POS slip photo (JPG/PNG/WEBP).
    Automatically crops background fabric/table, enhances contrast/sharpness,
    normalizes uneven shadows on low-score scans, and handles rotated phone photos.
    """
    if Image is None or pytesseract is None:
        return ""
    try:
        img = Image.open(io.BytesIO(image_bytes))
        img = ImageOps.exif_transpose(img)
        if auto_crop:
            img = _auto_crop_receipt_paper(img)
        gray_orig = ImageOps.grayscale(img)

        target_px = max(600, min(1600, int(target_short_edge or 1200)))
        short_edge = min(gray_orig.width, gray_orig.height)
        if short_edge > target_px + 150 or short_edge < target_px - 150:
            scale = _bounded_resize_scale(
                gray_orig.width, gray_orig.height, target_px / max(short_edge, 1)
            )
            resample = getattr(getattr(Image, "Resampling", Image), "LANCZOS", Image.BICUBIC)
            gray_orig = gray_orig.resize(
                (max(1, int(gray_orig.width * scale)), max(1, int(gray_orig.height * scale))),
                resample=resample,
            )

        gray_enhanced = ImageOps.autocontrast(gray_orig, cutoff=2)
        if ImageFilter is not None:
            gray_enhanced = gray_enhanced.filter(ImageFilter.UnsharpMask(radius=1.4, percent=140, threshold=3))
        if ImageEnhance is not None:
            gray_enhanced = ImageEnhance.Contrast(gray_enhanced).enhance(1.25)

        angles = [270, 90, 0] if (auto_rotate and gray_enhanced.width > gray_enhanced.height) else [0]
        best_text = ""
        best_score = -1
        best_angle = angles[0]
        psm6_cfg = "--oem 1 --psm 6 -c preserve_interword_spaces=1"

        for angle in angles:
            rotated = gray_enhanced.rotate(angle, expand=True) if angle != 0 else gray_enhanced
            candidate = pytesseract.image_to_string(rotated, lang="tur", config=psm6_cfg)
            sc = _score_ocr_receipt_text(candidate)
            if sc > best_score:
                best_score = sc
                best_text = candidate
                best_angle = angle
            if sc >= 60:
                break

        # Recover upside-down portrait photos if primary pass yielded near-zero receipt markers
        if auto_rotate and best_score < 20 and 180 not in angles:
            rotated_180 = gray_enhanced.rotate(180, expand=True)
            cand_180 = pytesseract.image_to_string(rotated_180, lang="tur", config=psm6_cfg)
            sc_180 = _score_ocr_receipt_text(cand_180)
            if sc_180 > best_score:
                best_score = sc_180
                best_text = cand_180
                best_angle = 180

        # Fallback for shadowed/faded thermal paper: illumination normalization + PSM 4/6
        if best_score < 60:
            base_rot = gray_orig.rotate(best_angle, expand=True) if best_angle != 0 else gray_orig
            norm_img = _normalize_receipt_illumination(base_rot)
            for cfg in (psm6_cfg, "--oem 1 --psm 4 -c preserve_interword_spaces=1"):
                cand = pytesseract.image_to_string(norm_img, lang="tur", config=cfg)
                sc = _score_ocr_receipt_text(cand)
                if sc > best_score:
                    best_score = sc
                    best_text = cand
                if sc >= 60:
                    break

        return best_text or ""
    except Exception:
        return ""


_STRICT_HEADER_METADATA_WORD_RE = re.compile(
    r"\b(?:mh|mah|mahallesi|cd|cad|caddesi|sk|sok|sokagi|blv|bulvari|apt|sitesi|"
    r"no|tel|fax|faks|vd|vkn|tckn|mersis|vergi|sicil|fatura|arsiv|earsiv|tarih|"
    r"kasiyer|sube|toplam|kdv|topkdv|fis|eku|zno|tesekkur|hosgeldiniz|www|http|com)\b"
)
_BARE_ADDR_NOUN_RE = re.compile(r"\b(?:mahalle|cadde|sokak|bulvar|kat|daire|blok|saat)\b")
_EXPLICIT_METADATA_PHRASES = (
    "bilgi fisi",
    "iyi gunler",
    "mali degeri",
    "e-arsiv",
    "vergi dairesi",
    "fis no",
    "z no",
    "eku no",
    "ticaret sicil",
    "tesekkur ederiz",
    "hosgeldiniz",
)
_ITEM_STRONG_ADDR_RE = re.compile(
    r"\b(?:mh|mah|mahalle|mahallesi|cad|cadde|caddesi|sk|sok|sokak|sokagi|blv|bulvar|bulvari)\b"
)
_ITEM_ANY_ADDR_RE = re.compile(
    r"\b(?:mh|mah|mahalle|mahallesi|cad|cadde|caddesi|sk|sok|sokak|sokagi|blv|bulvar|bulvari|apt|kat|daire|blok|sitesi|no)\b"
)
_ITEM_SUSPICIOUS_ADDR_RE = re.compile(
    r"\b(?:mh|mah|cad|cd|sk|sok|blv|apt|sitesi|vd|fax|faks|sube)\b"
)
_MERCHANT_ALLOWED_SHORT_TOKENS = {"a.s", "as", "ve", "tic", "san", "ltd", "sti", "ins", "gid", "pet"}


def _is_address_or_metadata_line(line: str) -> bool:
    """Detects address or receipt-header metadata lines when scanning for merchant names."""
    fold = _ascii_fold_tr(line)
    if _STRICT_HEADER_METADATA_WORD_RE.search(fold):
        return True
    if any(k in fold for k in _EXPLICIT_METADATA_PHRASES):
        return True
    # Trailing comma like "Örnek Mh," or "Merkez," is almost always an address fragment
    if line.rstrip().endswith(","):
        return True
    # Bare nouns (e.g. "bulvar", "cadde", "saat") can be real merchant names like "CADDE KAFE"
    # unless paired with digits/colons/commas or multiple address nouns.
    bare_hits = _BARE_ADDR_NOUN_RE.findall(fold)
    if bare_hits and (len(bare_hits) >= 2 or any(ch.isdigit() or ch in ":," for ch in line)):
        return True
    return False


def _is_explicit_item_metadata_line(clean_name: str) -> bool:
    """Returns True only when a priced line is unmistakably receipt metadata or a full address, never a product."""
    fold = _ascii_fold_tr(clean_name)
    if any(k in fold for k in _EXPLICIT_METADATA_PHRASES):
        return True
    if re.search(r"\b(?:mersis|vkn|tckn|www|http|https)\b", fold):
        return True
    # Require a street/neighborhood marker plus at least one additional address token (e.g. "ÖRNEK MH. ÇINAR CAD. NO:12")
    if _ITEM_STRONG_ADDR_RE.search(fold) and len(set(_ITEM_ANY_ADDR_RE.findall(fold))) >= 2:
        return True
    return False


def _is_plausible_merchant_line(line: str) -> bool:
    """Returns True only if a receipt header line looks like a real merchant name, not an address or OCR noise."""
    cleaned = re.sub(r"^[\s|!•·.,:;'\"`~#*_\-]+|[\s|!•·.:;'\"`~#*_\-]+$", "", line).strip()
    if not cleaned:
        return False
    is_short_upper_brand = len(cleaned) == 3 and cleaned.isalpha() and cleaned.isupper()
    if len(cleaned) < 4 and not is_short_upper_brand:
        return False
    # Reject dates, times, phones, tax IDs, and lines containing decimal prices
    if re.search(r"\d{2}[./:-]\d{2}", cleaned) or re.search(r"\d+[.,]\d{2}\b", cleaned):
        return False
    if _is_address_or_metadata_line(cleaned):
        return False
    non_space = [ch for ch in cleaned if not ch.isspace()]
    alpha_count = sum(1 for ch in non_space if ch.isalpha())
    digit_count = sum(1 for ch in non_space if ch.isdigit())
    if digit_count >= 5 or (digit_count / max(len(non_space), 1)) > 0.4:
        return False
    min_alpha = 3 if is_short_upper_brand else 4
    if alpha_count < min_alpha or ((alpha_count + digit_count) / max(len(non_space), 1)) < 0.72:
        return False
    # Reject short all-lowercase fragments like "asi", "ir", "ao"
    if len(cleaned) <= 5 and cleaned.islower():
        return False
    tokens = cleaned.split()
    if len(tokens) >= 2:
        tiny_noise = 0
        for tok in tokens:
            tok_letters = "".join(ch for ch in tok if ch.isalpha())
            tok_digits = sum(1 for ch in tok if ch.isdigit())
            tok_fold = _ascii_fold_tr(tok_letters)
            if tok_digits == 0 and len(tok_letters) <= 2 and tok_fold not in _MERCHANT_ALLOWED_SHORT_TOKENS:
                tiny_noise += 1
        if tiny_noise / len(tokens) >= 0.5:
            return False
    return True


def _is_garbage_item_name(raw_name: str, clean_name: str) -> bool:
    """Detects unmistakable OCR garbage or explicit metadata lines that are not real products."""
    if not clean_name or len(clean_name) < 2:
        return True
    alpha_count = sum(1 for ch in clean_name if ch.isalpha())
    if alpha_count < 2:
        return True
    # Short all-lowercase tokens like "asi", "ir", "ao"
    if len(clean_name) <= 3 and clean_name.islower():
        return True
    if _is_explicit_item_metadata_line(clean_name):
        return True
    non_space = [ch for ch in clean_name if not ch.isspace()]
    alnum_count = sum(1 for ch in non_space if ch.isalnum())
    if (alnum_count / max(len(non_space), 1)) < 0.40:
        return True
    # Check raw tokens for severe multi-token lowercase/parenthesized OCR noise like "OMRE p (c) ei"
    raw_tokens = raw_name.strip().split()
    if len(raw_tokens) >= 3:
        noise_tokens = 0
        for tok in raw_tokens:
            if re.fullmatch(r"\(\s*\w\s*\)", tok):
                noise_tokens += 1
                continue
            tok_letters = "".join(ch for ch in tok if ch.isalpha())
            tok_digits = sum(1 for ch in tok if ch.isdigit())
            if tok_digits == 0 and len(tok_letters) <= 2 and tok.islower():
                noise_tokens += 1
        if noise_tokens / len(raw_tokens) >= 0.6:
            return True
    return False


def _clean_item_name(raw_name: str, strip_unprefixed_tax_codes: bool = True) -> str:
    """Strips OCR column artifacts, tax-rate misreads (401/420/%01), and stray trailing symbols."""
    name = re.sub(r"^[\s|!•·.,:;'\"`~#*_\-]+", "", raw_name).strip()
    # A vertical pipe after product text is almost always a fold/column artifact (e.g. "COLGATE... | ao (c)")
    if "|" in name:
        before_pipe = name.split("|", 1)[0].strip()
        if sum(1 for ch in before_pipe if ch.isalpha()) >= 3:
            name = before_pipe
    # Remove stray lowercase copyright/trademark OCR artifacts like "(c)", "(r)" while keeping sizes like "(L)"
    name = re.sub(r"\s*\(\s*[cr]\s*\)", "", name)
    name = name.replace("©", "").replace("®", "")

    prev = None
    while prev != name:
        prev = name
        # Trailing punctuation and OCR artifacts
        name = re.sub(r"[\s.,;:!?|~`\"'“”‘’_*#-]+$", "", name).strip()
        # Trailing explicitly-prefixed tax codes (%01, *01, #1, “20, etc.)
        name = re.sub(
            r'\s+(?:[*%#"\'“”‘’](?:0?1|0?8|10|18|20|401|408|410|418|420)[.,]?|%\d{1,2}\.?)$',
            "",
            name,
            flags=re.IGNORECASE,
        ).strip()
        if strip_unprefixed_tax_codes:
            # Only strip bare 401/420/K01 or stray single-letter noise when no explicit %XX tax rate was already parsed
            name = re.sub(
                r"\s+(?:401|408|410|418|420|K0?1|K0?8|K10|K20)$",
                "",
                name,
                flags=re.IGNORECASE,
            ).strip()
            name = re.sub(r"\s+[OoaeicpI]\s*$", "", name).strip()

    # Strip leading barcodes (7+ digits) or stray symbols, but preserve real quantities/weights like "500 GR" or "3 LÜ"
    name = re.sub(r"^(?:\d{7,}|[#*_-]+)\s+", "", name).strip()
    name = re.sub(r"\s{2,}", " ", name)
    return name


def _looks_garbled_item_name(name: str) -> bool:
    """Flags noisy or suspicious priced item names so the user can review before saving."""
    non_space = [ch for ch in name if not ch.isspace()]
    if non_space:
        alnum_count = sum(1 for ch in non_space if ch.isalnum())
        if (alnum_count / len(non_space)) < 0.55:
            return True
    fold = _ascii_fold_tr(name)
    if _ITEM_SUSPICIOUS_ADDR_RE.search(fold):
        return True
    tokens = name.split()
    for tok in tokens:
        if len(tok) >= 14 and any(ch.isdigit() for ch in tok) and any(ch.isalpha() for ch in tok):
            return True
        if len(tok) >= 5 and re.search(r"[A-Za-z]\d[A-Za-z]", tok) and not re.search(r"(?i)^\d+(?:kg|gr|ml|lt|l|g)$", tok):
            return True
    return False



def parse_receipt_or_statement_text(raw_text: str, default_date: str = "") -> Dict[str, Any]:
    """
    Parses receipt or credit card statement text line-by-line.
    Extracts date, merchant, source type, and every line item (including 0.25 TL bags).
    """
    if not default_date:
        default_date = datetime.now().strftime("%Y-%m-%d")
    ref_date = _parse_iso_date_safe(default_date) or datetime.now().date()

    lines = [line.strip() for line in raw_text.splitlines() if line.strip()]

    detected_date = default_date
    date_detected = False
    saw_invalid_date = False
    date_pattern = re.compile(r"\b(\d{2})\s*[./-]\s*(\d{2})\s*[./-]\s*(\d{4})\b")
    iso_pattern = re.compile(r"\b(\d{4})-(\d{2})-(\d{2})\b")

    # Prioritize explicit TARİH / DATE header lines before scanning general header lines
    header_lines = lines[:25]
    prioritized_date_lines = [
        ln for ln in header_lines if any(k in _ascii_fold_tr(ln) for k in ("tarih", "date"))
    ] + [
        ln for ln in header_lines if not any(k in _ascii_fold_tr(ln) for k in ("tarih", "date"))
    ]

    for line in prioritized_date_lines:
        m_iso = iso_pattern.search(line)
        if m_iso:
            valid_iso = _validate_receipt_date(m_iso.group(1), m_iso.group(2), m_iso.group(3), ref_date=ref_date)
            if valid_iso:
                detected_date = valid_iso
                date_detected = True
                break
            saw_invalid_date = True
        m_tr = date_pattern.search(line)
        if m_tr:
            d, m, y = m_tr.group(1), m_tr.group(2), m_tr.group(3)
            valid_tr = _validate_receipt_date(y, m, d, ref_date=ref_date)
            if valid_tr:
                detected_date = valid_tr
                date_detected = True
                break
            saw_invalid_date = True

    detected_merchant = "Genel Harcama / Fiş"
    detected_tag = "#GENEL"
    merchant_uncertain = False
    upper_all = "\n".join(lines).upper()
    low_all = _ascii_fold_tr("\n".join(lines))
    for kw, clean_name, tag in KNOWN_MERCHANTS:
        if kw.upper() in upper_all:
            detected_merchant = clean_name
            detected_tag = tag
            break
    else:
        if any(k in low_all for k in ("birlesik magaza", "birlesik habaza", "birlesik mabaza", "bim birlesik")):
            detected_merchant, detected_tag = "BİM", "#BİM"
        elif any(k in low_all for k in ("al01", "a10l", "a1o1", "9480423762")):
            detected_merchant, detected_tag = "A101", "#A101"
        elif any(k in low_all for k in ("koclar petrol", "koclar patrol", "koclar bitrol")):
            detected_merchant, detected_tag = "Koçlar Petrol", "#KOCLAR_PETROL"
        else:
            for line in lines[:10]:
                if _is_plausible_merchant_line(line):
                    cleaned_m = re.sub(r"^[\s|!•·.,:;'\"`~#*_\-]+|[\s|!•·.,:;'\"`~#*_\-]+$", "", line).strip()
                    detected_merchant = cleaned_m[:30].strip()
                    detected_tag = normalize_merchant_tag(detected_merchant)
                    break
            else:
                merchant_uncertain = True

    ignore_line_keywords = [
        "toplam", "top.", "ara top", "genel top", "kdv", "topkdv", "nakit",
        "kredi kart", "banka kart", "k.karti", "b.karti", "k. karti", "b. karti",
        "temassız", "temassiz", "para üstü", "para ustu",
        "ödenecek", "odenecek", "fiş no", "fis no", "z no", "ekü no", "eku no",
        "mali değeri", "mali degeri", "mersis", "v.d.", "vd:", "vergi dairesi",
        "lisans no", "tic sic", "ada no", "fatura no",
        "teşekkür", "tesekkur", "iyi günler", "iyi gunler", "banka", "onay kodu",
        "onay no", "provizyon", "taksit", "ref no", "batch", "terminal", "işyeri no", "isyeri no"
    ]
    hard_footer_markers = (
        "topkdv", "topla koy", "kdv matrah", "kdv matrar", "kdv tutar",
        "kredi kart", "banka kart", "k.karti", "b.karti", "k. karti", "b. karti",
        "provizyon", "onay no", "onay kodu", "yapikredi", "yapi kredi"
    )
    soft_footer_markers = (
        "toplam", "ara top", "genel top", "odenecek",
        "kdv dahil tutar", "kov dahil tutar", "nakit", "temassiz", "para ustu"
    )

    items: List[Dict[str, Any]] = []

    # Pattern 1: Credit card statement row with date at beginning: DD.MM.YYYY DESCRIPTION AMOUNT
    stmt_pattern = re.compile(
        r"^(\d{2}[./-]\d{2}[./-]\d{4})\s+(.+?)\s+([*]?(?:\d{1,3}(?:[.,]\d{3})+|\d{1,5})[.,]\d{2})\s*(?:TL|₺)?$",
        re.IGNORECASE
    )

    # Pattern 2: Receipt line item with optional tax rate (%01, %1., %20 or OCR misread 401, 420) and trailing price:
    item_price_pattern = re.compile(
        r'^(.+?)\s+(?:(%\d{1,2}\.?|401|408|410|420|\*1[.,]|tl,)\s+)?([*xX"“”\'‘’«»~-]?(?:\d{1,3}(?:[.,]\d{3})+|\d{1,5})[.,]\d{2})\s*(?:TL|₺|[*|])?\s*$',
        re.IGNORECASE
    )

    # Quantity multiplier line like "2 ADET X 12,50 TL" or "0,750 KG X 49,90" or fuel "16,310 LI X 45,99"
    qty_line_pattern = re.compile(
        r"^\s*[\W_]*(\d+(?:[.,]\d+)?)\s*(?:AD(?:ET)?|KG|GR(?:AM)?|G|LT|LI|Lİ|L1|1T|L|ML|PK|PAKET)\.?\s*[xX*×]\s*(\d+(?:[.,]\d+)?)\s*(?:TL|₺)?\s*$",
        re.IGNORECASE
    )
    qty_prefix_pattern = re.compile(
        r"^\s*[\W_]*(\d+(?:[.,]\d+)?)\s*(?:[A-Za-zÇĞİÖŞÜçğıöşü.]{1,6})?\s*[xX*×]\s*$"
    )

    pending_qty = 1.0
    pending_unit_price = None
    is_statement_mode = False

    for line in lines:
        lower_line = _tr_lower(line)
        fold_line = _ascii_fold_tr(line)

        # Check if it's a quantity multiplier header line
        m_qty = qty_line_pattern.match(line)
        if m_qty:
            pending_qty = parse_turkish_number(m_qty.group(1)) or 1.0
            pending_unit_price = parse_turkish_number(m_qty.group(2))
            continue

        # Check if line is a summary/footer line (unless it explicitly says POŞET)
        is_bag_line = any(b in lower_line for b in ["poşet", "poset", "po$et"])
        if not is_bag_line and not is_statement_mode:
            if any(hm in fold_line for hm in hard_footer_markers) or re.search(r"\b(?:k|b)\.?\s*kart", fold_line):
                break
            if items and any(sm in fold_line for sm in soft_footer_markers):
                break
        if not is_bag_line and any(kw in lower_line for kw in ignore_line_keywords):
            continue

        # Try statement pattern first
        m_stmt = stmt_pattern.match(line)
        if m_stmt:
            is_statement_mode = True
            raw_d, desc, raw_amt = m_stmt.group(1), m_stmt.group(2).strip(), m_stmt.group(3)
            d_parts = re.split(r"[./-]", raw_d)
            item_date = (
                _validate_receipt_date(d_parts[2], d_parts[1], d_parts[0], ref_date=ref_date)
                if len(d_parts) == 3
                else None
            ) or detected_date
            price = abs(parse_turkish_number(raw_amt))
            if price > 0:
                cat, is_bag = detect_category(desc, detected_merchant)
                items.append({
                    "date": item_date,
                    "merchant": detected_merchant,
                    "item_name": desc,
                    "category": cat,
                    "quantity": 1,
                    "unit_price": price,
                    "total_price": price,
                    "is_bag": is_bag
                })
            continue

        # Try receipt item pattern
        m_item = item_price_pattern.match(line)
        if m_item:
            raw_name = m_item.group(1).strip()
            has_explicit_tax = bool(m_item.group(2))
            raw_price = m_item.group(3).strip().lstrip('xX*"“”\'‘’«»~')

            # Guard against quantity * unit-price lines that slipped past qty_line_pattern
            m_qprefix = qty_prefix_pattern.match(raw_name)
            if m_qprefix:
                pending_qty = parse_turkish_number(m_qprefix.group(1)) or 1.0
                pending_unit_price = abs(parse_turkish_number(raw_price)) or None
                continue

            # Clean leading OCR symbols, column pipes, trailing tax rate/misreads, and stray codes
            clean_name = _clean_item_name(raw_name, strip_unprefixed_tax_codes=not has_explicit_tax)

            if _is_garbage_item_name(raw_name, clean_name):
                continue

            norm_name = _tr_lower(clean_name)
            fold_name = _ascii_fold_tr(clean_name)
            if not is_bag_line and re.search(
                r"\b(?:topla|toplam|topkdv|kdv|kov|kart|karti|nakit|tutar|odenecek|provizyon|onay|puan|matrah|matrar)\b",
                fold_name,
            ):
                continue

            is_discount = (
                raw_price.startswith("-")
                or any(dk in norm_name for dk in ("indirim", "iskonto", "kampanya", "promosyon", "ind."))
            )
            parsed_num = parse_turkish_number(raw_price)
            total_price = -abs(parsed_num) if is_discount else abs(parsed_num)
            if total_price == 0:
                continue

            # Inline quantity check e.g. "EKMEK (2 X 10,00)"
            qty = pending_qty
            unit_p = pending_unit_price if pending_unit_price else round(total_price / qty, 2)

            cat, is_bag = detect_category(clean_name, detected_merchant)
            if is_bag_line:
                is_bag = True
            items.append({
                "date": detected_date,
                "merchant": detected_merchant,
                "item_name": clean_name,
                "category": cat,
                "quantity": qty,
                "unit_price": unit_p,
                "total_price": total_price,
                "is_bag": is_bag,
                "ocr_needs_review": _looks_garbled_item_name(clean_name),
            })

            pending_qty = 1.0
            pending_unit_price = None

    # Check if receipt has a known TOPLAM or payment line to reconcile OCR '*' -> '4' prefix errors (e.g. *99,00 -> 499,00)
    declared_total = 0.0
    total_tail_re = re.compile(r'(?:^|[\s:])([*xX"“”\'‘’«»~]?(?:\d{1,3}(?:[.,]\d{3})+|\d{1,5})[.,]\d{2})\s*(?:TL|₺|[*|])?\s*$')
    for line in lines:
        low_l = _ascii_fold_tr(line)
        if ("odenecek" in low_l or "kdv dahil" in low_l or "kov dahil" in low_l or ("toplam" in low_l and "topkdv" not in low_l)):
            m_tot = total_tail_re.search(line)
            if m_tot:
                declared_total = parse_turkish_number(m_tot.group(1).lstrip('xX*"“”\'‘’«»~'))
                if declared_total > 0:
                    break
    if declared_total <= 0:
        for line in lines:
            low_l = _ascii_fold_tr(line)
            if re.search(r"k\.?\s*kart|b\.?\s*kart|kredi\s*kart|banka\s*kart|nakit|temassiz", low_l):
                m_tot = total_tail_re.search(line)
                if m_tot:
                    declared_total = parse_turkish_number(m_tot.group(1).lstrip('xX*"“”\'‘’«»~'))
                    if declared_total > 0:
                        break

    if declared_total > 0 and items:
        current_sum = round(sum(i["total_price"] for i in items), 2)
        if current_sum > declared_total:
            for i in items:
                p_str = f"{i['total_price']:.2f}"
                if p_str.startswith("4") and len(p_str) >= 6:
                    stripped_p = round(float(p_str[1:]), 2)
                    diff = round(i["total_price"] - stripped_p, 2)
                    if round(current_sum - diff, 2) >= declared_total - 1.0:
                        i["total_price"] = stripped_p
                        i["unit_price"] = round(stripped_p / max(i["quantity"], 1), 2)
                        current_sum = round(current_sum - diff, 2)

        # Self-check against leaked summary/payment line equal to declared_total when other items already sum to declared_total
        if len(items) >= 2:
            current_sum = round(sum(i["total_price"] for i in items), 2)
            for idx, it in enumerate(items):
                if abs(it["total_price"] - declared_total) <= 0.50:
                    rest_sum = round(current_sum - it["total_price"], 2)
                    if rest_sum > 0 and abs(rest_sum - declared_total) <= 2.0:
                        items.pop(idx)
                        break

    # Fallback for POS Slips or PDF Invoices (Vodafone / Elektrik / Su / Doğalgaz Faturası) where a single total exists
    if not items:
        slip_total_pattern = re.compile(
            r"(?:ÖDENECEK\s+TUTAR|ODENECEK\s+TUTAR|FATURA\s+TUTARI|GENEL\s+TOPLAM|TUTAR|SATIŞ|SATIS|TOPLAM|TOTAL|ÖDEME|ODEME)[:\s*₺TL]*([*]?(?:\d{1,3}(?:[.,]\d{3})+|\d{1,5})[.,]\d{2})",
            re.IGNORECASE
        )
        full_text = "\n".join(lines)
        m_slip = slip_total_pattern.search(full_text)
        slip_price = abs(parse_turkish_number(m_slip.group(1))) if m_slip else 0.0
        if slip_price <= 0 and declared_total > 0:
            slip_price = declared_total
        if slip_price > 0:
            is_vdf = "vodafone" in full_text.lower() or detected_tag == "#VODAFONE"
            if is_vdf:
                detected_merchant = "Vodafone"
                detected_tag = "#VODAFONE"
                cat, is_bag = "Fatura", False
                item_title = "Vodafone Cep Telefonu Faturası (Şahsi)"
            else:
                cat, is_bag = detect_category(detected_merchant, full_text[:200])
                item_title = f"{detected_merchant} Fatura / Slip Harcaması"
            items.append({
                "date": detected_date,
                "merchant": detected_merchant,
                "item_name": item_title,
                "category": cat,
                "quantity": 1,
                "unit_price": slip_price,
                "total_price": slip_price,
                "is_bag": is_bag
            })

    total_extracted = round(sum(i["total_price"] for i in items), 2)
    bag_count = sum(int(i["quantity"]) for i in items if i.get("is_bag"))

    for it in items:
        it["merchant_tag"] = detected_tag
        enforce_bill_and_special_rules(it)

    warnings: List[str] = []
    if not date_detected:
        if saw_invalid_date:
            warnings.append("Fişteki tarih geçersiz veya ileri bir yıl olarak okundu; bugünün tarihi seçildi, lütfen kontrol edin.")
        else:
            warnings.append("Fiş tarihi okunamadı; bugünün tarihi seçildi, lütfen kontrol edin.")
    if merchant_uncertain:
        warnings.append("Mağaza adı net okunamadı; kaydetmeden önce mağaza adını kontrol edin.")
    if any(i.get("ocr_needs_review") for i in items):
        warnings.append("Bazı ürün adları bulanık okundu; kaydetmeden önce satırları kontrol edin.")

    return {
        "date": detected_date,
        "date_detected": date_detected,
        "date_uncertain": not date_detected,
        "merchant": detected_merchant,
        "merchant_uncertain": merchant_uncertain,
        "merchant_tag": detected_tag,
        "item_count": len(items),
        "bag_count": bag_count,
        "total_amount": total_extracted,
        "declared_total": declared_total,
        "items": items,
        "warnings": warnings,
        "raw_text_preview": "\n".join(lines[:40])
    }
