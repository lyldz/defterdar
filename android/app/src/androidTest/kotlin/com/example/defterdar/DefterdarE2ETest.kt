package com.example.defterdar

import android.Manifest
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate

/**
 * Gerçek arayüz üzerinden uçtan uca test: CI'da emülatör + yerel Defterdar sunucusu (10.0.2.2:8799) ile çalışır.
 * Sunucu önceden tests/e2e_api_stress.py ile ~1 aylık veriyle doldurulur.
 * Yeni 4 sekmeli (Özet, İşlemler, Ödemeler, Diğer) + ortada + paneli arayüzünü doğrular.
 */
@RunWith(AndroidJUnit4::class)
class DefterdarE2ETest {
    @get:Rule val rule = createEmptyComposeRule()

    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx: Context = inst.targetContext
    private val server = InstrumentationRegistry.getArguments().getString("server") ?: "http://10.0.2.2:8799"
    private val pin = InstrumentationRegistry.getArguments().getString("pin") ?: "0000"
    private val outDir by lazy { File(ctx.getExternalFilesDir(null), "e2e").apply { mkdirs() } }
    private val report = StringBuilder()
    private val layoutIssues = linkedSetOf<String>()
    private val today = LocalDate.now()

    private fun log(s: String) { Log.i("DefterdarE2E", s); report.appendLine(s) }

    // --- yardımcılar ---
    private fun shell(cmd: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand(cmd)).bufferedReader().readText()

    private fun shot(name: String) {
        rule.waitForIdle()
        inst.uiAutomation.takeScreenshot()?.let { bmp ->
            File(outDir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 90, it) }
        }
    }

    private fun exists(m: SemanticsMatcher) = rule.onAllNodes(m).fetchSemanticsNodes().isNotEmpty()

    private fun waitFor(m: SemanticsMatcher, timeout: Long = 20_000, what: String = m.description) {
        try { rule.waitUntil(timeout) { exists(m) } } catch (e: Throwable) {
            shot("HATA_${System.currentTimeMillis()}")
            File(outDir, "report.txt").writeText(report.toString())
            throw AssertionError("Beklenen görünmedi: $what", e)
        }
    }

    private fun waitText(t: String, timeout: Long = 20_000) = waitFor(hasText(t, substring = true), timeout, "\"$t\"")

    private fun SemanticsNodeInteraction.scrollSafe(): SemanticsNodeInteraction {
        try { performScrollTo() } catch (_: Throwable) { }
        return this
    }

    private fun field(label: String, substring: Boolean = false) =
        rule.onAllNodes(hasSetTextAction() and hasText(label, substring = substring)).onLast()

    private fun type(label: String, value: String, substring: Boolean = false) {
        field(label, substring = substring).scrollSafe().performTextReplacement(value)
    }

    private val snack = listOf("kaydedildi.", "eklendi.", "güncellendi.", "silindi.", "işlendi.")
        .map { hasText(it, substring = true) }.reduce { a, b -> a or b }

    private fun waitSnackGone() {
        try { rule.waitUntil(8_000) { !exists(snack) } } catch (_: Throwable) { }
    }

    private fun click(text: String, substring: Boolean = false) {
        waitSnackGone()
        rule.onAllNodes(hasText(text, substring = substring) and hasClickAction() and !navItem(text))
            .onFirst().scrollSafe().performClick()
        rule.waitForIdle()
    }

    private fun sheetClick(text: String, substring: Boolean = false) {
        waitSnackGone()
        rule.onAllNodes(hasText(text, substring = substring) and hasClickAction() and !navItem(text))
            .onLast().scrollSafe().performClick()
        rule.waitForIdle()
    }

    private fun chip(text: String) {
        waitSnackGone()
        val rows = rule.onAllNodes(hasScrollToIndexAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange))
        for (i in rows.fetchSemanticsNodes().indices.reversed()) {
            try { rows[i].performScrollToNode(hasText(text)); break } catch (_: Throwable) { }
        }
        sheetClick(text)
    }

    /** Otomatik gönderim her zaman olmaz (ilk giriş, iki kullanıcı): o zaman ✓ tuşuna basılır. */
    private fun enterPin() {
        pin.forEach { click(it.toString()) }
        val confirm = hasContentDescription("Giriş Yap") and hasClickAction()
        if (exists(confirm)) rule.onAllNodes(confirm).onFirst().performClick()
    }

    private fun scrollTo(m: SemanticsMatcher) {
        waitSnackGone()
        rule.onAllNodes(hasScrollToIndexAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
            .onLast().performScrollToNode(m)
        rule.waitForIdle()
    }

    private fun clickTopRow(description: String) {
        scrollTop()
        rule.onAllNodes(hasContentDescription(description) and hasClickAction()).onFirst().scrollSafe().performClick()
    }

    private fun scrollTop() {
        waitSnackGone()
        rule.onAllNodes(hasScrollToIndexAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
            .onFirst().performScrollToIndex(0)
        rule.waitForIdle()
    }

    private fun hideKeyboard() { try { Espresso.closeSoftKeyboard() } catch (_: Throwable) { } }

    private fun timed(label: String, block: () -> Unit): Long {
        val t0 = SystemClock.uptimeMillis()
        block()
        rule.waitForIdle()
        val ms = SystemClock.uptimeMillis() - t0
        log("SÜRE  %-38s %5d ms".format(label, ms))
        return ms
    }

    private fun navItem(label: String) = hasText(label) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)

    private fun nav(label: String) = timed("sekme → $label") {
        rule.onNode(navItem(label)).performClick()
    }

    private fun openAddPanel() {
        waitSnackGone()
        rule.onNode(hasContentDescription("Hızlı Ekle") and hasClickAction()).performClick()
        waitFor(hasText("Harcama") and hasClickAction(), 10_000, "+ paneli")
        rule.waitForIdle()
    }

    private fun selectAddKind(kind: String) {
        waitSnackGone()
        rule.onAllNodes(hasText(kind) and hasClickAction()).onLast().performClick()
        rule.waitForIdle()
    }

    private fun pickCategoryInAdd(cat: String) {
        if (exists(hasText(cat) and hasClickAction())) {
            sheetClick(cat)
            return
        }
        val rows = rule.onAllNodes(hasScrollToIndexAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange))
        for (i in rows.fetchSemanticsNodes().indices) {
            try { rows[i].performScrollToNode(hasText("Tümü…")); break } catch (_: Throwable) { }
        }
        sheetClick("Tümü…")
        waitText("Kategori Seçin")
        rule.onNode(hasSetTextAction() and hasText("Kategori ara...")).performTextReplacement(cat.take(4))
        rule.onAllNodes(hasText(cat) and hasClickAction()).onLast().performClick()
        rule.waitForIdle()
    }

    private fun pickCategoryInEdit(cat: String) {
        click("Kategori:", substring = true)
        waitText("Kategori Seçin")
        rule.onNode(hasSetTextAction() and hasText("Kategori ara...")).performTextReplacement(cat.take(4))
        rule.onAllNodes(hasText(cat) and hasClickAction()).onLast().performClick()
        rule.waitForIdle()
    }

    private fun openMorePage(title: String) {
        nav("Diğer")
        waitSnackGone()
        if (exists(hasText("‹ Diğer") and hasClickAction())) {
            click("‹ Diğer")
            waitFor(hasText("Planlama"), 10_000, "Diğer menüsü")
        }
        scrollTo(hasText(title))
        click(title)
        waitText("‹ Diğer")
    }

    private fun api(path: String): JSONObject {
        val c = URL(server + path).openConnection() as HttpURLConnection
        return try { JSONObject(c.inputStream.bufferedReader().readText()) } finally { c.disconnect() }
    }

    private fun expensesOnServer(): List<JSONObject> {
        val arr = api("/api/ledger").getJSONObject("ledger").getJSONArray("expenses")
        return (0 until arr.length()).map { arr.getJSONObject(it) }
    }

    private fun assertSummaryConsistent(tag: String) {
        val d = api("/api/ledger")
        val exps = d.getJSONObject("ledger").getJSONArray("expenses")
        val sum = (0 until exps.length()).sumOf { exps.getJSONObject(it).getDouble("total_price") }
        val shown = d.getJSONObject("summary").getDouble("total_expenses_all")
        assertEquals("$tag: özet toplamı kayıtlarla tutarsız", sum, shown, 0.05)
    }

    /** 390dp ekranda yatay taşma ve 48dp altı dokunma alanı denetimi (semantik ağaç üzerinden). */
    private fun layoutAudit(screen: String) {
        rule.waitForIdle()
        val dens = ctx.resources.displayMetrics.density
        val minPx = 47.5f * dens
        rule.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().forEach { root ->
            val w = root.boundsInRoot.width
            fun label(n: SemanticsNode) = n.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }
                ?: n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString() ?: "#${n.id}"
            fun walk(n: SemanticsNode, inHScroll: Boolean) {
                val h = inHScroll || n.config.contains(SemanticsProperties.HorizontalScrollAxisRange)
                val b = n.boundsInRoot
                if (!h && b.width > 1f && (b.right > w + 2f || b.left < -2f)) {
                    layoutIssues += "TAŞMA [$screen] '${label(n)}' sağ=${(b.right / dens).toInt()}dp ekran=${(w / dens).toInt()}dp"
                }
                if (n.config.contains(SemanticsActions.OnClick) && !n.config.contains(SemanticsProperties.Disabled)) {
                    val t = n.touchBoundsInRoot
                    if (t.width in 1f..minPx || t.height in 1f..minPx) {
                        layoutIssues += "DOKUNMA<48dp [$screen] '${label(n)}' ${(t.width / dens).toInt()}x${(t.height / dens).toInt()}dp"
                    }
                }
                n.children.forEach { walk(it, h) }
            }
            walk(root, false)
        }
    }

    private fun scrollJank(label: String, list: SemanticsMatcher) {
        shell("dumpsys gfxinfo ${ctx.packageName} reset")
        val t0 = SystemClock.uptimeMillis()
        repeat(6) { rule.onAllNodes(list).onFirst().performTouchInput { swipeUp(durationMillis = 250) }; rule.waitForIdle() }
        repeat(6) { rule.onAllNodes(list).onFirst().performTouchInput { swipeDown(durationMillis = 250) }; rule.waitForIdle() }
        val ms = SystemClock.uptimeMillis() - t0
        val g = shell("dumpsys gfxinfo ${ctx.packageName}")
        val pick = { k: String -> g.lineSequence().firstOrNull { it.trim().startsWith(k) }?.trim() ?: "$k ?" }
        log("KAYDIRMA $label: ${ms}ms | ${pick("Total frames rendered")} | ${pick("Janky frames:")} | ${pick("50th percentile")} | ${pick("90th percentile")} | ${pick("99th percentile")}")
    }

    private fun confirmDelete(doneText: String) {
        rule.onNode(hasText("Sil") and hasClickAction() and !hasContentDescription("Sil")).performClick()
        waitText(doneText)
    }

    @Test
    fun birAylikVeriIleTumArayuz() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            inst.uiAutomation.grantRuntimePermission(ctx.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }
        ctx.getSharedPreferences("defterdar_prefs", Context.MODE_PRIVATE).edit().putString("server_url", server).commit()
        val tLaunch = SystemClock.uptimeMillis()
        ActivityScenario.launch(MainActivity::class.java)

        // 1) PIN kilidi → Özet
        waitFor(hasText("9") and hasClickAction(), 30_000, "PIN tuş takımı")
        log("SÜRE  soğuk açılış → PIN ekranı               ${SystemClock.uptimeMillis() - tLaunch} ms")
        shot("01_pin"); layoutAudit("PIN")
        timed("PIN girişi → Özet") {
            enterPin()
            waitFor(navItem("İşlemler"), 30_000, "alt menü")
        }
        val startCount = expensesOnServer().size
        log("Sunucudaki başlangıç harcama sayısı: $startCount")

        // 2) Yeni 4 sekme + ortada + paneli + Özet detay
        listOf("Özet", "İşlemler", "Ödemeler", "Diğer").forEachIndexed { i, t ->
            nav(t); shot("02_${i}_$t"); layoutAudit(t)
        }
        nav("Özet")
        assertTrue("Dönem sonucu görünmedi", exists(hasText("Dönem geliri", substring = true)))
        assertTrue("Ortak harcama dokunmadan görünmedi", exists(hasText("Ortak harcama")))
        click("Giren / çıkan", substring = true)
        waitText("Giren")
        waitText("Hesapta kalan")
        shot("02_4_Ozet_detay")
        click("Gizle", substring = true)

        openAddPanel()
        shot("02_5_Add_panel"); layoutAudit("+ Paneli")
        Espresso.pressBack(); rule.waitForIdle()

        // İşlemler → Analiz (grafikler)
        nav("İşlemler")
        click("Analiz")
        scrollTo(hasContentDescription("Kategori dağılımı grafiği"))
        scrollTo(hasContentDescription("Günlük harcama grafiği"))
        assertTrue("grafik yok", exists(hasContentDescription("Günlük harcama grafiği")))
        shot("02_6_Analiz_grafikler")

        // Gizlilik modu aç/kapa
        nav("Özet")
        rule.onNode(hasContentDescription("Tutarları Gizle")).performClick(); rule.waitForIdle(); shot("03_gizli")
        rule.onNode(hasContentDescription("Tutarları Göster")).performClick(); rule.waitForIdle()

        // Dönem seçici
        val cycles = api("/api/ledger").getJSONObject("summary").getJSONArray("available_cycles")
        if (cycles.length() > 1) {
            val prev = cycles.getJSONObject(1).getString("label")
            val cur = cycles.getJSONObject(0).getString("label")
            rule.onNode(hasContentDescription("Dönem Seç", substring = true) and hasClickAction()).performClick()
            waitText("Hesap Dönemi Seçin"); shot("04_donem_sheet"); layoutAudit("Dönem seçici")
            timed("dönem değiştir → önceki") { click(prev) }
            shot("04_onceki_donem")
            rule.onNode(hasContentDescription("Dönem Seç", substring = true) and hasClickAction()).performClick()
            waitText("Hesap Dönemi Seçin")
            timed("dönem değiştir → güncel") { click(cur) }
        }

        // 3) + Paneli: boş açıklama → kategori adı (hızlı harcama)
        openAddPanel()
        selectAddKind("Harcama")
        rule.onAllNodes(hasSetTextAction()).onFirst().performTextReplacement("77,50")
        hideKeyboard()
        pickCategoryInAdd("Market")
        timed("hızlı harcama (boş açıklama)") { sheetClick("KAYDET"); waitText("Harcama kaydedildi.") }
        assertTrue(
            "boş açıklamalı harcamaya kategori adı yazılmadı",
            expensesOnServer().any { it.getString("item_name") == "Market" && kotlin.math.abs(it.getDouble("total_price") - 77.5) < 0.01 }
        )

        // + Paneli: 6 dolu harcama (tüm alanlar, kart, tekrar, Taş Ocağı, takvim, +1 Poşet)
        val cats = listOf("Fırın & Unlu Mamul", "Manav & Pazar", "Kasap & Şarküteri", "Su & İçecek", "Market", "Fırın & Unlu Mamul")
        cats.forEachIndexed { i, cat ->
            openAddPanel()
            selectAddKind("Harcama")
            rule.onAllNodes(hasSetTextAction()).onFirst().performTextReplacement(if (i % 2 == 0) "${123 + i},45" else "${50 + i}")
            hideKeyboard()
            pickCategoryInAdd(cat)
            sheetClick(if (i % 2 == 0) "Şahsi" else "Ortak")
            sheetClick(if (i % 3 == 0) "Nakit" else "Kart")
            if (i == 4) { chip("Garanti • Bonus"); shot("05_kart_secimi") }
            type("Mağaza (opsiyonel)", "UI Market $i")
            type("Açıklama (boşsa:", "UI ürün $i", substring = true)
            hideKeyboard()
            sheetClick("Tarih, poşet ve tekrar", substring = true)
            type("Tarih (YYYY-AA-GG)", today.minusDays(i.toLong()).toString())
            hideKeyboard()
            if (i == 5) rule.onAllNodes(isToggleable()).onFirst().scrollSafe().performClick() // Taş Ocağı
            if (i == 0) {
                rule.onNode(hasContentDescription("Takvim")).scrollSafe().performClick()
                waitText("Seç"); shot("05_takvim"); click("Seç")
            }
            if (i == 1) { shot("05_harcama_formu_dolu"); layoutAudit("Harcama formu") }
            if (i == 2) rule.onAllNodes(isToggleable())[1].scrollSafe().performClick() // Her dönem tekrarla
            timed("harcama kaydet #$i") { sheetClick("KAYDET"); waitText("Harcama kaydedildi.") }
        }
        openAddPanel()
        selectAddKind("Harcama")
        timed("+1 Poşet") { sheetClick("+1 Poşet"); waitText("1 Poşet eklendi.") }
        val names = expensesOnServer().map { it.getString("item_name") }
        repeat(6) { assertTrue("UI ürün $it sunucuya ulaşmadı", "UI ürün $it" in names) }
        val led = api("/api/ledger").getJSONObject("ledger")
        assertTrue("tekrarlayan oluşmadı", led.getJSONArray("recurring").toString().contains("UI ürün 2"))
        assertTrue("kart bağlanmadı", expensesOnServer().first { it.getString("item_name") == "UI ürün 4" }.optString("card_id").isNotBlank())

        // Boş tutar hatası
        openAddPanel()
        selectAddKind("Harcama")
        rule.onAllNodes(hasSetTextAction()).onFirst().performTextReplacement("")
        hideKeyboard()
        sheetClick("KAYDET")
        waitText("Geçerli bir tutar girin.")
        shot("05_bos_form_hatasi")

        // Fatura (Ev, Vodafone, Aidat)
        selectAddKind("Fatura")
        sheetClick("Doğalgaz")
        type("Tutar *", "1234,56"); type("Kurum (Enerjisa, İGDAŞ…)", "İGDAŞ"); type("Tarih", today.minusDays(3).toString()); hideKeyboard()
        shot("06_fatura"); layoutAudit("Fatura formu")
        timed("ev faturası kaydet") { sheetClick("Ev Faturasını Kaydet"); waitText("Ev faturası kaydedildi.") }

        openAddPanel(); selectAddKind("Fatura"); sheetClick("Vodafone")
        type("Tutar *", "449,90"); type("Tarih", today.minusDays(2).toString()); type("Not", "Kasım hattı"); hideKeyboard()
        timed("vodafone kaydet") { sheetClick("Vodafone Kaydet"); waitText("Vodafone faturası kaydedildi.") }

        openAddPanel(); selectAddKind("Fatura"); sheetClick("Aidat")
        type("Aidat Ayı (YYYY-AA)", today.plusMonths(2).toString().substring(0, 7)); type("Tutar *", "750"); hideKeyboard()
        sheetClick("Ödenmedi")
        timed("aidat ekle") { sheetClick("Aidat Dönemi Ekle"); waitText("Aidat dönemi eklendi.") }

        // Gelir (Maaş & KMH, Ek Gelir, Kesinti)
        openAddPanel(); selectAddKind("Gelir")
        type("Açıklama", "UI Maaş"); type("Hak Edilen", "60000"); type("Kesilen", "12500,50"); type("Hesaba Net Yatan *", "47499,50")
        type("Banka", "Ziraat"); type("KMH Kesintisi", "850,25"); hideKeyboard()
        shot("07_maas"); layoutAudit("Maaş formu")
        timed("maaş kaydet") { sheetClick("Maaş & KMH Kaydet"); waitText("Maaş kaydedildi.") }

        openAddPanel(); selectAddKind("Gelir"); sheetClick("Ek Gelir")
        type("Tutar *", "2500"); chip("Prim & İkramiye"); type("Açıklama (boşsa:", "UI Freelance", substring = true)
        type("Tarih", today.minusDays(4).toString()); hideKeyboard(); shot("07_ek_gelir")
        timed("ek gelir kaydet") { sheetClick("Ek Gelir Kaydet"); waitText("Ek gelir kaydedildi.") }

        openAddPanel(); selectAddKind("Gelir"); sheetClick("Kesinti")
        type("Tutar *", "99,99"); type("Banka / Kurum", "Garanti"); chip("Banka Kesintisi / Masraf")
        type("Açıklama (boşsa:", "UI Kart aidatı", substring = true); type("Tarih", today.minusDays(5).toString()); hideKeyboard()
        timed("kesinti kaydet") { sheetClick("Kesintiyi Kaydet"); waitText("Kesinti kaydedildi.") }
        val inc = api("/api/ledger").getJSONObject("ledger").getJSONArray("incomes").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
            .first { it.getString("title") == "UI Freelance" }
        assertEquals("ek gelir kategorisi", "Prim & İkramiye", inc.getString("category"))
        assertEquals("ek gelir tarihi", today.minusDays(4).toString(), inc.getString("date"))

        // Borç (Elden/Altın, Kredi Kartı)
        openAddPanel(); selectAddKind("Borç")
        type("Alacaklı Kişi *", "UI Teyze"); sheetClick("Çeyrek"); type("Miktar (Gram / Adet / Tutar) *", "2"); type("Not", "düğün"); hideKeyboard()
        shot("08_borc"); layoutAudit("Borç formu")
        timed("altın borcu kaydet") { sheetClick("Borcu Kaydet"); waitText("Borç kaydedildi.") }

        openAddPanel(); selectAddKind("Borç"); sheetClick("Kredi Kartı")
        type("Banka *", "UI Bank"); type("Kart Adı / Dönem *", "UI Kart"); type("Dönem Borcu *", "8750,40"); type("Asgari", "2625,12")
        type("Son Ödeme (YYYY-AA-GG)", today.plusDays(10).toString()); hideKeyboard()
        timed("kredi kartı kaydet") { sheetClick("Kredi Kartı Borcunu Kaydet"); waitText("Kredi kartı borcu kaydedildi.") }
        assertSummaryConsistent("ekleme sonrası")

        // 4) İşlemler → Giderler: kompakt üst alan, arama ikonu, filtre özeti, detay paneli ile düzenleme ×15, silme ×10
        nav("İşlemler")
        click("Giderler")
        waitText("işlem")
        scrollJank("Giderler listesi", SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
        rule.onNode(hasContentDescription("Ara") and hasClickAction()).performClick(); rule.waitForIdle()
        val search = rule.onAllNodes(hasSetTextAction()).onFirst()
        timed("arama 'Migros'") { search.performTextReplacement("Migros") }
        assertTrue("arama sonucu yok", exists(hasText("Migros", substring = true)))
        shot("09_arama"); hideKeyboard()
        rule.onNode(hasContentDescription("Aramayı Kapat") and hasClickAction()).performClick(); rule.waitForIdle()
        timed("filtre Şahsi") { click("Şahsi") }
        waitText("Şahsi:")
        timed("filtre Ortak Ev") { click("Ortak Ev") }
        waitText("Ortak Ev:")
        timed("filtre Tümü") { click("Tümü") }
        waitText("Tümü:")

        if (exists(hasText("kalem", substring = true) and hasClickAction())) {
            click("kalem", substring = true)
            waitText("Düzenle")
            shot("09_fis_detay")
            Espresso.pressBack(); rule.waitForIdle()
        }

        fun openTopExpenseDetail() {
            scrollTop()
            rule.onAllNodes(hasText("−", substring = true) and hasClickAction()).onFirst().performClick()
            waitText("Düzenle")
        }

        val editCats = listOf("Yeme & İçme", "Market", "Giyim & Ayakkabı")
        val beforeEdit = expensesOnServer().associateBy { it.getString("id") }
        val inSheet = hasAnyAncestor(hasScrollAction() and hasAnyDescendant(hasText("Harcama Kalemini Düzenle")))
        val lockedInUi = BooleanArray(15)
        repeat(15) { i ->
            openTopExpenseDetail()
            if (i == 0) { shot("10_detay_sheet"); layoutAudit("Detay paneli") }
            sheetClick("Düzenle")
            waitText("Harcama Kalemini Düzenle")
            if (i == 0) { shot("10_duzenle_sheet"); layoutAudit("Düzenleme sayfası") }
            type("Tarih", today.minusDays(16L + i).toString())
            type("Mağaza", "UI Düzenlenen $i")
            type("Ürün / Açıklama", "UI düzenleme $i")
            type("Adet", "1")
            type("Toplam Tutar", "${200 + i},${10 + i}")
            hideKeyboard()
            pickCategoryInEdit(editCats[i % 3])
            val scopeChip = hasText(if (i % 2 == 0) "Şahsi" else "Ortak Ev") and hasClickAction() and inSheet
            lockedInUi[i] = !exists(scopeChip)
            if (!lockedInUi[i]) { rule.onNode(scopeChip).scrollSafe().performClick(); rule.waitForIdle() }
            sheetClick(if (i % 2 == 0) "Nakit / Banka" else "Kredi Kartı")
            timed("düzenle kaydet #$i") { click("Değişiklikleri Kaydet"); waitText("Harcama güncellendi.") }
        }
        val afterEdit = expensesOnServer()
        repeat(15) { i ->
            val e = afterEdit.firstOrNull { it.getString("item_name") == "UI düzenleme $i" }
            assertTrue("düzenleme $i sunucuda yok", e != null)
            assertEquals("düzenleme $i tutar", (200 + i) + (10 + i) / 100.0, e!!.getDouble("total_price"), 0.001)
            assertEquals("düzenleme $i tarih", today.minusDays(16L + i).toString(), e.getString("date"))
            val old = beforeEdit.getValue(e.getString("id"))
            assertEquals("düzenleme $i kategori", editCats[i % 3], e.getString("category"))
            val locked = old.optBoolean("lock_scope")
            assertEquals("düzenleme $i kapsam çipi yalnız sabit kayıtta gizli", locked, lockedInUi[i])
            val scope = if (locked) old.getString("expense_scope") else if (i % 2 == 0) "sahsi" else "ortak"
            assertEquals("düzenleme $i kapsam", scope, e.getString("expense_scope"))
        }
        assertSummaryConsistent("düzenleme sonrası")

        val beforeDel = expensesOnServer().size
        repeat(10) { i ->
            openTopExpenseDetail()
            sheetClick("Sil")
            waitText("Harcamayı Sil")
            if (i == 0) shot("11_sil_onay")
            timed("sil #$i") { confirmDelete("Harcama silindi.") }
        }
        rule.waitUntil(10_000) { expensesOnServer().size == beforeDel - 10 }
        assertSummaryConsistent("silme sonrası")

        // İşlemler → Gelirler
        click("Gelirler")
        waitText("Gelir:")
        waitText("UI Freelance")
        shot("09_gelirler"); layoutAudit("Gelirler")

        // 5) Ödemeler → Faturalar ve Borçlar
        nav("Ödemeler")
        click("Faturalar")
        if (exists(hasText("Öde") and hasClickAction())) timed("aidat öde") { click("Öde"); waitText("Aidat ödendi") }
        shot("11_faturalar")
        scrollJank("Faturalar", hasScrollAction())

        click("Borçlar")
        scrollTo(hasText("Öde") and hasClickAction())
        click("Öde")
        rule.onAllNodes(hasSetTextAction()).onFirst().performTextReplacement("1000,50")
        rule.onAllNodes(hasSetTextAction()).onLast().performTextReplacement(today.toString())
        hideKeyboard(); shot("12_odeme_sheet"); layoutAudit("Ödeme sayfası")
        timed("borç/kart ödemesi") { sheetClick("Ödemeyi Kaydet"); waitText("ödemesi işlendi") }
        waitSnackGone(); rule.onAllNodes(hasContentDescription("Sil") and hasClickAction()).onFirst().performClick()
        timed("borç sil") { confirmDelete("silindi") }
        waitSnackGone(); rule.onAllNodes(hasContentDescription("Düzenle") and hasClickAction()).onFirst().performClick()
        waitText("Düzenle"); shot("12_kayit_duzenle"); layoutAudit("Kayıt düzenleme")
        rule.onAllNodes(hasSetTextAction()).onFirst().performTextReplacement("UI Düzenlenen Alacaklı")
        hideKeyboard()
        timed("borç düzenle kaydet") { sheetClick("Değişiklikleri Kaydet"); waitText("Kayıt güncellendi.") }
        scrollJank("Borçlar", hasScrollAction())

        // 6) Diğer alt sayfaları: Planlama, Raporlar, Kurlar, Yemek Sicili, 4 ayrı Ayar sayfası
        openMorePage("Planlama")
        scrollTo(hasText("Tekrarlayan İşlemler"))
        shot("14_planlama"); layoutAudit("Planlama")
        fun budgets() = api("/api/ledger").getJSONObject("summary").getJSONObject("by_group")
            .let { g -> g.keys().asSequence().map { g.getJSONObject(it).optDouble("budget", 0.0) }.filter { it > 0.0 }.toList() }
        val budgetButton = if (budgets().isEmpty()) "Bütçe Belirle" else "Düzenle"
        scrollTo(hasText(budgetButton))
        click(budgetButton)
        waitText("Dönemlik Bütçe")
        rule.onAllNodes(hasSetTextAction())[0].performTextReplacement("3000")
        hideKeyboard()
        timed("bütçe kaydet") { sheetClick("Değişiklikleri Kaydet"); waitText("Bütçe limitleri kaydedildi.") }
        assertTrue("bütçe sunucuya yazılmadı: ${budgets()}", 3000.0 in budgets())

        openMorePage("Raporlar")
        assertTrue("PDF butonu yok", exists(hasText("PDF Dönem Karnesi Paylaş")))
        assertTrue("CSV butonu yok", exists(hasText("Excel (CSV) Paylaş")))
        shot("14_raporlar")

        openMorePage("Altın & Döviz Kurları")
        assertTrue("Canlı kur butonu yok", exists(hasText("Canlı Piyasa Kurlarını Çek")))
        shot("14_kurlar")

        openMorePage("Taş Ocağı Yemek Sicili")
        assertTrue("Yemek sicili toplamı yok", exists(hasText("Toplam")))
        shot("14_yemek_sicili")

        openMorePage("Kategoriler & Yedekleme")
        scrollTo(hasSetTextAction() and hasText("Yeni kategori adı..."))
        rule.onNode(hasSetTextAction() and hasText("Yeni kategori adı...")).performTextReplacement("UI Hobi")
        hideKeyboard()
        click("Ekle")
        rule.waitUntil(15_000) {
            api("/api/ledger").getJSONObject("ledger").getJSONObject("categories").getJSONArray("expenses").toString().contains("UI Hobi")
        }

        openMorePage("Fiş OCR & Arayüz")
        scrollTo(hasSetTextAction() and hasText("OCR Kenar (px)"))
        type("OCR Kenar (px)", "1000"); hideKeyboard()
        scrollTo(hasText("Ayarları Kaydet"))
        timed("ayar kaydet") { click("Ayarları Kaydet"); waitText("Ayarlar kaydedildi.") }
        shot("15_ayarlar_ocr")

        openMorePage("Güvenlik & Sunucu")
        scrollTo(hasText("Güncellemeleri Denetle"))
        assertTrue("Güncelleme denetle yok", exists(hasText("Güncellemeleri Denetle")))
        shot("15_ayarlar_guvenlik")

        // 7) Kilitle → taslak sıfırlama doğrulaması → tekrar giriş
        nav("Özet")
        openAddPanel()
        selectAddKind("Harcama")
        rule.onAllNodes(hasSetTextAction()).onFirst().performTextReplacement("987,65")
        hideKeyboard()
        Espresso.pressBack(); rule.waitForIdle() // panel kapanır ama kilit açılmadan taslak durmalı
        rule.onNode(hasContentDescription("Kilitle")).performClick()
        waitFor(hasText("9") and hasClickAction(), 15_000, "PIN ekranı")
        timed("yeniden giriş") { enterPin(); waitFor(navItem("İşlemler"), 30_000) }
        openAddPanel()
        assertFalse("kilit sonrası + paneli taslağı sıfırlanmadı!", exists(hasText("987,65")))
        Espresso.pressBack(); rule.waitForIdle()

        // 8) Bellek & yerleşim raporu
        val mem = shell("dumpsys meminfo ${ctx.packageName}").lineSequence().firstOrNull { it.trim().startsWith("TOTAL PSS") || it.trim().startsWith("TOTAL") }
        log("BELLEK ${mem?.trim()}")
        log("Son harcama sayısı: ${expensesOnServer().size} (başlangıç $startCount)")

        log("\nYERLEŞİM BULGULARI (${layoutIssues.size}):")
        layoutIssues.forEach { log("  $it") }
        File(outDir, "report.txt").writeText(report.toString())
        assertTrue("Yatay taşma bulundu:\n" + layoutIssues.filter { it.startsWith("TAŞMA") }.joinToString("\n"),
            layoutIssues.none { it.startsWith("TAŞMA") })
    }
}
