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

    private fun field(label: String) = rule.onNode(hasSetTextAction() and hasText(label))

    private fun type(label: String, value: String) {
        field(label).scrollSafe().performTextReplacement(value)
    }

    // Snackbar alttaki Kaydet/Sil düğmelerinin üstüne biniyor; tıklamadan önce kaybolmasını bekle.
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

    /** Yatay çip listesindeki seçeneği görünür alana getirip tıklar. */
    private fun chip(text: String) {
        waitSnackGone()
        val rows = rule.onAllNodes(hasScrollToIndexAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange))
        for (i in rows.fetchSemanticsNodes().indices.reversed()) {
            try { rows[i].performScrollToNode(hasText(text)); break } catch (_: Throwable) { }
        }
        click(text)
    }

    /** LazyColumn'da henüz oluşturulmamış öğeyi listeyi kaydırarak getirir. */
    private fun scrollTo(m: SemanticsMatcher) {
        waitSnackGone()
        rule.onAllNodes(hasScrollToIndexAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
            .onFirst().performScrollToNode(m)
        rule.waitForIdle()
    }

    /** Bakiye ekranının alt sekmesi ("Özet & Hedefler" / "Analiz & Grafikler"). */
    private fun overviewTab(label: String) {
        scrollTo(hasText(label))
        rule.onNode(hasText(label) and hasClickAction()).performClick()
        rule.waitForIdle()
    }

    /** Alt sayfadaki (sheet) seçenek: arkadaki listede aynı yazılı çip olduğundan son kök hedeflenir. */
    private fun sheetClick(text: String) {
        waitSnackGone()
        rule.onAllNodes(hasText(text) and hasClickAction()).onLast().scrollSafe().performClick()
        rule.waitForIdle()
    }

    /** Listeyi başa alıp ilk satırın ikon düğmesine basar. */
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

    // NavigationBarItem ikon açıklamasını temizler; sekme rolü + etiket metniyle bulunur.
    private fun navItem(label: String) = hasText(label) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)

    private fun nav(label: String) = timed("sekme → $label") {
        rule.onNode(navItem(label)).performClick()
    }

    private fun selectMode(mode: String) {
        val tiles = mapOf("Harcama" to "Hızlı Harcama", "Fatura & Aidat" to "Fatura & Aidat", "Maaş & Gelir" to "Maaş & Gelir")
        if (exists(hasText("Eklemek istediğiniz işlem türünü seçin"))) {
            click(tiles.getValue(mode))
            return
        }
        // mod çipleri listenin ilk öğesi; aşağı kaydırılınca bellekten atılır, önce başa dön
        rule.onAllNodes(hasScrollToIndexAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
            .onFirst().performScrollToIndex(0)
        // başa kaydırıldıktan sonra ilk yatay liste mod çipleridir (kaydırınca "Fiş / PDF" bellekten atılabiliyor)
        val row = rule.onAllNodes(hasScrollToIndexAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange)).onFirst()
        waitSnackGone()
        // dar ekranda son çipler kısmen ekran dışında; "var" görünse de tıklama boşa gider
        row.performTouchInput { if (mode in listOf("Maaş & Gelir", "Elden Borç & Kart")) swipeLeft() else swipeRight() }
        rule.waitForIdle()
        click(mode)
    }

    private fun pickCategory(cat: String) {
        click("Kategori:", substring = true)
        waitText("Kategori Seçin")
        rule.onNode(hasSetTextAction() and hasText("Kategori ara...")).performTextReplacement(cat.take(4))
        rule.onAllNodes(hasText(cat) and hasClickAction()).onLast().performClick()
        rule.waitForIdle()
    }

    private fun api(path: String): JSONObject {
        // Uygulamanın CookieHandler'ı (oturum çerezi) aynı süreçte paylaşılır.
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
        // Girişten sonra açılan bildirim izni penceresi uygulamayı örtmesin
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            inst.uiAutomation.grantRuntimePermission(ctx.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }
        ctx.getSharedPreferences("defterdar_prefs", Context.MODE_PRIVATE).edit().putString("server_url", server).commit()
        val tLaunch = SystemClock.uptimeMillis()
        ActivityScenario.launch(MainActivity::class.java)

        // 1) PIN kilidi
        waitFor(hasText("9") and hasClickAction(), 30_000, "PIN tuş takımı")
        log("SÜRE  soğuk açılış → PIN ekranı               ${SystemClock.uptimeMillis() - tLaunch} ms")
        shot("01_pin"); layoutAudit("PIN")
        timed("PIN girişi → Bakiye") {
            pin.forEach { click(it.toString()) }
            waitFor(navItem("Harcamalar"), 30_000, "alt menü")
        }
        val startCount = expensesOnServer().size
        log("Sunucudaki başlangıç harcama sayısı: $startCount")

        // 2) Tüm sekmeler: geçiş süresi + ekran görüntüsü + yerleşim denetimi
        listOf("Bakiye", "Harcamalar", "Ekle", "Faturalar", "Borçlar").forEachIndexed { i, t -> nav(t); shot("02_${i}_$t"); layoutAudit(t) }
        timed("sekme → Ayarlar") { rule.onNode(hasContentDescription("Ayarlar") and hasClickAction()).performClick() }
        shot("02_5_Ayarlar"); layoutAudit("Ayarlar")
        nav("Bakiye")
        overviewTab("Analiz & Grafikler")
        scrollTo(hasContentDescription("Kategori dağılımı grafiği"))
        scrollTo(hasContentDescription("Günlük harcama grafiği"))
        assertTrue("grafik yok", exists(hasContentDescription("Günlük harcama grafiği")))
        shot("02_6_Bakiye_grafikler")
        scrollJank("Bakiye", hasScrollAction())

        // Gizlilik modu aç/kapa
        rule.onNode(hasContentDescription("Tutarları Gizle")).performClick(); rule.waitForIdle(); shot("03_gizli")
        rule.onNode(hasContentDescription("Tutarları Göster")).performClick(); rule.waitForIdle()

        // Dönem seçici (tarih aralığı)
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

        // 3) Ekle: tüm formlar, tüm alanlar dolu
        nav("Ekle")
        selectMode("Harcama")
        val cats = listOf("Fırın & Unlu Mamul", "Manav & Pazar", "Kasap & Şarküteri", "Su & İçecek", "Market", "Fırın & Unlu Mamul")
        cats.forEachIndexed { i, cat ->
            type("Tarih (YYYY-AA-GG)", today.minusDays(i.toLong()).toString())
            type("Market / İşyeri (Örn: BİM, Fırın)", "UI Market $i")
            type("Ürün / Açıklama *", "UI ürün $i")
            type("Tutar *", if (i % 2 == 0) "${123 + i},45" else "${50 + i}")
            hideKeyboard()
            pickCategory(cat)
            click(if (i % 2 == 0) "Şahsi" else "Ortak Ev")
            click(if (i % 3 == 0) "Nakit / Banka" else "Kredi Kartı")
            if (i == 5) rule.onAllNodes(isToggleable()).onFirst().scrollSafe().performClick()  // Taş Ocağı anahtarı
            if (i == 0) { // tarih seçici aç/kapat
                rule.onNode(hasContentDescription("Takvim")).scrollSafe().performClick()
                waitText("Seç"); shot("05_takvim"); click("Seç")
            }
            if (i == 1) { shot("05_harcama_formu_dolu"); layoutAudit("Harcama formu") }
            if (i == 2) rule.onAllNodes(isToggleable())[1].scrollSafe().performClick()  // Her dönem tekrarla
            if (i == 4) { chip("Garanti • Bonus"); shot("05_kart_secimi") }
            timed("harcama kaydet #$i") { click("Kaydet"); waitText("Harcama kaydedildi.") }
        }
        timed("+1 Poşet") { click("+1 Poşet"); waitText("1 Poşet eklendi.") }
        val names = expensesOnServer().map { it.getString("item_name") }
        repeat(6) { assertTrue("UI ürün $it sunucuya ulaşmadı", "UI ürün $it" in names) }
        val led = api("/api/ledger").getJSONObject("ledger")
        assertTrue("tekrarlayan oluşmadı", led.getJSONArray("recurring").toString().contains("UI ürün 2"))
        assertTrue("kart bağlanmadı", expensesOnServer().first { it.getString("item_name") == "UI ürün 4" }.optString("card_id").isNotBlank())
        // boş form: patlamamalı, hata göstermeli
        type("Ürün / Açıklama *", ""); type("Tutar *", ""); hideKeyboard(); click("Kaydet")
        waitText("geçerli bir tutar"); shot("05_bos_form_hatasi")

        selectMode("Fatura & Aidat")
        click("Doğalgaz")
        type("Tarih", today.minusDays(3).toString()); type("Kurum (Enerjisa, İGDAŞ...)", "İGDAŞ"); type("Tutar *", "1234,56"); hideKeyboard()
        shot("06_fatura"); layoutAudit("Fatura formu")
        timed("ev faturası kaydet") { click("Ev Faturasını Kaydet"); waitText("Ev faturası kaydedildi.") }
        click("Vodafone")
        type("Tarih", today.minusDays(2).toString()); type("Tutar *", "449,90"); type("Not", "Kasım hattı"); hideKeyboard()
        timed("vodafone kaydet") { click("Vodafone (Şahsi) Kaydet"); waitText("Vodafone faturası kaydedildi.") }
        click("Aidat")
        type("Aidat Ayı (YYYY-AA)", today.plusMonths(2).toString().substring(0, 7)); type("Tutar *", "750"); hideKeyboard()
        click("Ödenmedi")
        timed("aidat ekle") { click("Aidat Dönemi Ekle"); waitText("Aidat dönemi eklendi.") }

        selectMode("Maaş & Gelir")
        type("Açıklama", "UI Maaş"); type("Hak Edilen", "60000"); type("Kesilen", "12500,50"); type("Hesaba Net Yatan *", "47499,50")
        type("Banka", "Ziraat"); type("KMH Kesintisi", "850,25"); hideKeyboard()
        shot("07_maas"); layoutAudit("Maaş formu")
        timed("maaş kaydet") { click("Maaş & KMH Kaydet"); waitText("Maaş kaydedildi.") }
        click("Ek Gelir")
        type("Gelir Açıklaması *", "UI Freelance"); chip("Prim & İkramiye"); type("Tarih", today.minusDays(4).toString())
        type("Tutar *", "2500"); hideKeyboard(); shot("07_ek_gelir")
        timed("ek gelir kaydet") { click("Ek Gelir Kaydet"); waitText("Ek gelir kaydedildi.") }
        click("Kesinti")
        type("Banka / Kurum", "Garanti"); type("Kesinti Açıklaması *", "UI Kart aidatı"); chip("Banka Kesintisi / Masraf")
        type("Tarih", today.minusDays(5).toString()); type("Tutar *", "99,99"); hideKeyboard()
        timed("kesinti kaydet") { click("Kesintiyi Kaydet"); waitText("Kesinti kaydedildi.") }
        val inc = api("/api/ledger").getJSONObject("ledger").getJSONArray("incomes").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
            .first { it.getString("title") == "UI Freelance" }
        assertEquals("ek gelir kategorisi", "Prim & İkramiye", inc.getString("category"))
        assertEquals("ek gelir tarihi", today.minusDays(4).toString(), inc.getString("date"))

        selectMode("Elden Borç & Kart")
        type("Alacaklı Kişi *", "UI Teyze"); click("Çeyrek"); type("Miktar (Gram / Adet / Tutar) *", "2"); type("Not", "düğün"); hideKeyboard()
        shot("08_borc"); layoutAudit("Borç formu")
        timed("altın borcu kaydet") { click("Borcu Kaydet"); waitText("Borç kaydedildi.") }
        click("Kredi Kartı")
        type("Banka *", "UI Bank"); type("Kart Adı / Dönem *", "UI Kart"); type("Dönem Borcu *", "8750,40"); type("Asgari", "2625,12")
        type("Son Ödeme (YYYY-AA-GG)", today.plusDays(10).toString()); hideKeyboard()
        timed("kredi kartı kaydet") { click("Kredi Kartı Borcunu Kaydet"); waitText("Kredi kartı borcu kaydedildi.") }
        assertSummaryConsistent("ekleme sonrası")

        // 4) Fişler: kaydırma, arama, filtre, düzenleme ×15, silme ×10
        nav("Harcamalar")
        scrollJank("Fişler listesi", SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
        val search = rule.onAllNodes(hasSetTextAction()).onFirst()
        timed("arama 'Migros'") { search.performTextReplacement("Migros") }
        assertTrue("arama sonucu yok", exists(hasText("Migros", substring = true)))
        shot("09_arama"); hideKeyboard()
        timed("filtre Şahsi") { click("Şahsi") }
        timed("filtre Ortak Ev") { click("Ortak Ev") }
        timed("filtre Tümü") { click("Tümü", substring = true) }
        rule.onNode(hasContentDescription("Temizle")).performClick(); rule.waitForIdle()
        if (exists(hasText("Kalemleri Gör"))) { click("Kalemleri Gör"); shot("09_fis_acik")
            // dokunuş açık kartın ortasındaki kalem satırına denk geliyor; kartın tıklama eylemini doğrudan çağır
            rule.onAllNodes(hasText("Gizle") and hasClickAction()).onFirst().performSemanticsAction(SemanticsActions.OnClick)
            rule.waitForIdle()
            assertTrue("fiş kartı kapanmadı", !exists(hasText("Gizle") and hasClickAction()))
        }

        val editCats = listOf("Yeme & İçme", "Market", "Giyim & Ayakkabı")
        val beforeEdit = expensesOnServer().associateBy { it.getString("id") }
        // yalnızca düzenleme sayfasının içi: arkadaki listede aynı yazılı filtre çipleri var
        val inSheet = hasAnyAncestor(hasScrollAction() and hasAnyDescendant(hasText("Harcama Kalemini Düzenle")))
        val lockedInUi = BooleanArray(15)
        repeat(15) { i ->
            // düzenlenen kayıt eski tarihe taşınınca liste onu takip ediyor; en yeni (düzenlenmemiş) kayıtlara dön
            clickTopRow("Düzenle")
            waitText("Harcama Kalemini Düzenle")
            if (i == 0) { shot("10_duzenle_sheet"); layoutAudit("Düzenleme sayfası") }
            type("Tarih", today.minusDays(16L + i).toString())
            type("Mağaza", "UI Düzenlenen $i")
            type("Ürün / Açıklama", "UI düzenleme $i")
            type("Adet", "1")
            type("Toplam Tutar", "${200 + i},${10 + i}")
            hideKeyboard()
            pickCategory(editCats[i % 3])
            // fatura/aidat kayıtlarının kapsamı sabit: sayfada kapsam çipi yok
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
            clickTopRow("Sil")
            waitText("Harcamayı Sil")
            if (i == 0) shot("11_sil_onay")
            timed("sil #$i") { confirmDelete("Harcama silindi.") }
        }
        rule.waitUntil(10_000) { expensesOnServer().size == beforeDel - 10 }
        assertSummaryConsistent("silme sonrası")

        // 5) Faturalar: aidat öde
        nav("Faturalar")
        if (exists(hasText("Öde") and hasClickAction())) timed("aidat öde") { click("Öde"); waitText("Aidat ödendi") }
        scrollJank("Faturalar", hasScrollAction())

        // 6) Borçlar: ödeme + kayıt silme
        nav("Borçlar")
        scrollTo(hasText("Öde") and hasClickAction())
        click("Öde")
        rule.onAllNodes(hasSetTextAction()).onFirst().performTextReplacement("1000,50")
        rule.onAllNodes(hasSetTextAction()).onLast().performTextReplacement(today.toString())
        hideKeyboard(); shot("12_odeme_sheet"); layoutAudit("Ödeme sayfası")
        timed("borç/kart ödemesi") { click("Ödemeyi İşle"); waitText("ödemesi işlendi") }
        waitSnackGone(); rule.onAllNodes(hasContentDescription("Sil") and hasClickAction()).onFirst().performClick()
        timed("borç sil") { confirmDelete("silindi") }
        scrollJank("Borçlar", hasScrollAction())

        // Borç düzenleme (yeni)
        waitSnackGone(); rule.onAllNodes(hasContentDescription("Düzenle") and hasClickAction()).onFirst().performClick()
        waitText("Düzenle"); shot("12_kayit_duzenle"); layoutAudit("Kayıt düzenleme")
        rule.onAllNodes(hasSetTextAction()).onFirst().performTextReplacement("UI Düzenlenen Alacaklı")
        hideKeyboard()
        timed("borç düzenle kaydet") { click("Değişiklikleri Kaydet"); waitText("Kayıt güncellendi.") }

        // 7) Ayarlar: kategori ekle + ayar kaydet
        rule.onNode(hasContentDescription("Ayarlar") and hasClickAction()).performClick(); rule.waitForIdle()
        scrollTo(hasSetTextAction() and hasText("Yeni kategori adı..."))
        rule.onNode(hasSetTextAction() and hasText("Yeni kategori adı...")).performTextReplacement("UI Hobi")
        hideKeyboard()
        click("Ekle")
        rule.waitUntil(15_000) {
            api("/api/ledger").getJSONObject("ledger").getJSONObject("categories").getJSONArray("expenses").toString().contains("UI Hobi")
        }
        scrollTo(hasSetTextAction() and hasText("Bildirim (ms)"))
        type("Bildirim (ms)", "3000"); hideKeyboard()
        scrollTo(hasText("Tüm Ayarları Kaydet"))
        click("Tüm Ayarları Kaydet")
        shot("13_ayarlar_alt")

        // Bakiye: tekrarlayanlar + bütçe limiti
        nav("Bakiye")
        overviewTab("Özet & Hedefler")
        scrollTo(hasText("Tekrarlayan İşlemler"))
        shot("14_tekrarlayanlar")
        overviewTab("Analiz & Grafikler")
        // limit yoksa düğme "Bütçe Belirle", varsa "Düzenle" (tohum veri limit tanımlıyor)
        fun budgets() = api("/api/ledger").getJSONObject("summary").getJSONObject("by_group")
            .let { g -> g.keys().asSequence().map { g.getJSONObject(it).optDouble("budget", 0.0) }.filter { it > 0.0 }.toList() }
        val budgetButton = if (budgets().isEmpty()) "Bütçe Belirle" else "Düzenle"
        scrollTo(hasText(budgetButton))
        click(budgetButton)
        waitText("Dönemlik Bütçe")
        rule.onAllNodes(hasSetTextAction())[0].performTextReplacement("3000")
        hideKeyboard()
        timed("bütçe kaydet") { click("Değişiklikleri Kaydet"); waitText("Bütçe limitleri kaydedildi.") }
        assertTrue("bütçe sunucuya yazılmadı: ${budgets()}", 3000.0 in budgets())
        scrollTo(hasText("Bütçe Limitleri"))
        shot("15_butce")

        // 8) Kilitle → tekrar giriş
        rule.onNode(hasContentDescription("Kilitle")).performClick()
        waitFor(hasText("9") and hasClickAction(), 15_000, "PIN ekranı")
        timed("yeniden giriş") { pin.forEach { click(it.toString()) }; waitFor(navItem("Harcamalar"), 30_000) }

        // 9) Bellek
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
