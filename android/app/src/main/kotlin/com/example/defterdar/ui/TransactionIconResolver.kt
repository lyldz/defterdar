package com.example.defterdar.ui

import java.util.Locale

/**
 * İşlem rozeti için tema uyumlu yumuşak renk tonu.
 * Gerçek renk değerleri [com.example.defterdar.ui.theme.DefterdarColors] üzerinden çözülür.
 */
enum class BadgeTone {
    EMERALD,
    AMBER,
    ORANGE,
    SKY,
    ACCENT,
    DANGER,
    VIOLET,
    NEUTRAL
}

/**
 * İşlem satırları, özet son işlemler, detay panelleri ve gelirler için tekil simge türleri.
 */
enum class TransactionIconKind(val tone: BadgeTone) {
    BAKERY(BadgeTone.AMBER),
    CAFE(BadgeTone.AMBER),
    FOOD(BadgeTone.ORANGE),
    MARKET(BadgeTone.EMERALD),
    PHARMACY(BadgeTone.DANGER),
    HEALTH(BadgeTone.DANGER),
    GAS(BadgeTone.ORANGE),
    ELECTRICITY(BadgeTone.AMBER),
    WATER(BadgeTone.SKY),
    INTERNET(BadgeTone.ACCENT),
    FUEL(BadgeTone.ORANGE),
    TRANSPORT(BadgeTone.ACCENT),
    CLOTHING(BadgeTone.VIOLET),
    HOME_GOODS(BadgeTone.SKY),
    HOME(BadgeTone.ACCENT),
    SUBSCRIPTION(BadgeTone.VIOLET),
    EDUCATION(BadgeTone.ACCENT),
    CARD(BadgeTone.ACCENT),
    DEBT_GOLD(BadgeTone.AMBER),
    INCOME(BadgeTone.EMERALD),
    SHOPPING(BadgeTone.VIOLET),
    DEFAULT(BadgeTone.NEUTRAL)
}

/**
 * Harcama, gelir veya kesinti kaydının kategori, başlık ve satıcı bilgisine göre
 * tek merkezden simge ve renk tonu belirler.
 *
 * Öncelik sırası:
 * 1. Özgül kategori adı (ör. "Fırın & Unlu Mamul", "Doğalgaz Faturası", "Market").
 * 2. Kategori boş, genel ("Diğer", "Genel") veya şemsiye ("Fatura", "Yeme & İçme", "Sağlık" vb.) ise
 *    başlık ve satıcı adındaki anahtar kelimeler.
 * 3. Şemsiye kategorinin kendi varsayılan simgesi.
 * 4. Gelir kayıtları için [TransactionIconKind.INCOME], diğer tanınmayanlar için [TransactionIconKind.DEFAULT].
 */
object TransactionIconResolver {

    private val TR_LOCALE: Locale = Locale.forLanguageTag("tr-TR")
    private val TOKEN_SPLIT_REGEX = Regex("[^a-z0-9]+")

    private val GENERIC_CATEGORIES = setOf(
        "",
        "diger",
        "genel",
        "harcama",
        "gider",
        "muhtelif",
        "cesitli",
        "diger gider",
        "diger harcama",
        "tanimsiz"
    )

    private val UMBRELLA_CATEGORY_FALLBACKS: Map<String, TransactionIconKind> = mapOf(
        "fatura" to TransactionIconKind.ELECTRICITY,
        "faturalar" to TransactionIconKind.ELECTRICITY,
        "yeme icme" to TransactionIconKind.FOOD,
        "disarida yeme kafe" to TransactionIconKind.FOOD,
        "gida" to TransactionIconKind.MARKET,
        "gida market" to TransactionIconKind.MARKET,
        "su icecek" to TransactionIconKind.WATER,
        "saglik" to TransactionIconKind.HEALTH,
        "saglik medikal" to TransactionIconKind.HEALTH,
        "akaryakit ulasim" to TransactionIconKind.TRANSPORT,
        "arac ulasim" to TransactionIconKind.TRANSPORT,
        "ulasim" to TransactionIconKind.TRANSPORT,
        "ev yasam" to TransactionIconKind.HOME,
        "ev faturalar aidat" to TransactionIconKind.HOME,
        "giyim kisisel bakim" to TransactionIconKind.CLOTHING,
        "kisisel bakim giyim" to TransactionIconKind.CLOTHING,
        "alisveris" to TransactionIconKind.SHOPPING,
        "iletisim teknoloji egitim" to TransactionIconKind.INTERNET,
        "sosyal eglence tatil" to TransactionIconKind.SUBSCRIPTION
    )

    private data class MatchRule(
        val kind: TransactionIconKind,
        val wholeWords: Set<String> = emptySet(),
        val wordPrefixes: Set<String> = emptySet(),
        val phrases: Set<String> = emptySet()
    )

    private val RULES: List<MatchRule> = listOf(
        MatchRule(
            kind = TransactionIconKind.PHARMACY,
            wholeWords = setOf("ilac", "ilaci", "ilaclar", "hap", "kapsul", "merhem", "surup", "damla"),
            wordPrefixes = setOf("eczane", "ilac", "serum", "vitamin", "recete", "antibiyotik", "takviye"),
            phrases = setOf("agri kesici")
        ),
        MatchRule(
            kind = TransactionIconKind.BAKERY,
            wholeWords = setOf("pasta", "pide", "lavas", "acma", "corek", "galeta"),
            wordPrefixes = setOf("firin", "ekmek", "ekmeg", "simit", "pogaca", "borek", "pastane", "kruvasan"),
            phrases = setOf("unlu mamul")
        ),
        MatchRule(
            kind = TransactionIconKind.CAFE,
            wholeWords = setOf("cay", "cayi", "caylar", "sahlep", "salep", "espresso", "latte", "mocha", "americano", "cappuccino"),
            wordPrefixes = setOf("kafe", "cafe", "kahve", "cayhane"),
            phrases = setOf("cay ocag")
        ),
        MatchRule(
            kind = TransactionIconKind.GAS,
            wholeWords = setOf("gaz", "gazi", "tup", "tupu"),
            wordPrefixes = setOf("dogalgaz", "kombi", "isitma"),
            phrases = setOf("dogal gaz")
        ),
        MatchRule(
            kind = TransactionIconKind.WATER,
            wholeWords = setOf("su", "suyu", "sular"),
            wordPrefixes = setOf("damacana"),
            phrases = setOf("su fatura", "icme su")
        ),
        MatchRule(
            kind = TransactionIconKind.SHOPPING,
            wordPrefixes = setOf("elektronik", "bilgisayar")
        ),
        MatchRule(
            kind = TransactionIconKind.INTERNET,
            wholeWords = setOf("gsm", "wifi", "hat", "hatti", "sms", "adsl", "vdsl"),
            wordPrefixes = setOf("internet", "telefon", "fiber", "telekom", "operator"),
            phrases = setOf("cep fatura", "mobil hat", "ev internet")
        ),
        MatchRule(
            kind = TransactionIconKind.ELECTRICITY,
            wordPrefixes = setOf("elektrik", "enerji", "aydinlatma")
        ),
        MatchRule(
            kind = TransactionIconKind.FUEL,
            wholeWords = setOf("lpg"),
            wordPrefixes = setOf("akaryakit", "benzin", "motorin", "mazot", "yakit", "istasyon", "pompa")
        ),
        MatchRule(
            kind = TransactionIconKind.EDUCATION,
            wholeWords = setOf("kurs", "kursu", "kurslar", "ders", "dersi", "sinav", "sinavi"),
            wordPrefixes = setOf("egitim", "kitap", "kirtasiye", "okul", "dershane", "universite", "ogrenim", "defter", "kalem")
        ),
        MatchRule(
            kind = TransactionIconKind.SUBSCRIPTION,
            wholeWords = setOf("film", "filmi", "dizi", "dizisi", "hobi", "bulut", "cloud"),
            wordPrefixes = setOf("abonelik", "uyelik", "dijital", "yazilim", "uygulama", "lisans", "muzik", "sinema", "konser", "tiyatro", "etkinlik"),
            phrases = setOf("spor salon")
        ),
        MatchRule(
            kind = TransactionIconKind.CLOTHING,
            wholeWords = setOf("mont", "montu", "ceket", "corap", "kazak", "gomlek", "elbise", "canta", "terzi"),
            wordPrefixes = setOf("giyim", "ayakkabi", "kiyafet", "tekstil", "pantolon", "tisort", "aksesuar", "kuafor", "berber", "kozmetik"),
            phrases = setOf("kuru temizleme", "ic giyim", "kisisel bakim")
        ),
        MatchRule(
            kind = TransactionIconKind.HOME_GOODS,
            wholeWords = setOf("tava", "tabak", "bardak", "perde", "hali", "ampul"),
            wordPrefixes = setOf("mobilya", "zuccaciye", "caydanlik", "tencere", "temizlik", "deterjan", "tadilat", "hirdavat", "tamirat", "dekorasyon", "nevresim", "yastik", "supurge"),
            phrases = setOf("ev esya", "beyaz esya", "mutfak esya")
        ),
        MatchRule(
            kind = TransactionIconKind.TRANSPORT,
            wholeWords = setOf("hgs", "ogs", "mtv", "arac", "araci", "oto", "tren", "ucak", "taksi", "taksici"),
            wordPrefixes = setOf("ulasim", "otobus", "metro", "tramvay", "vapur", "feribot", "dolmus", "minibus", "bilet", "otopark", "lastik", "kasko", "istanbulkart", "kentkart", "ankarakart", "bursakart", "izmirim"),
            phrases = setOf("arac bakim", "oto yikama", "trafik sigorta")
        ),
        MatchRule(
            kind = TransactionIconKind.FOOD,
            wholeWords = setOf("tost", "corba", "kofte", "balik", "pilav", "pizza", "doner", "kebap"),
            wordPrefixes = setOf("restoran", "lokanta", "yemek", "yemeg", "lahmacun", "burger", "hamburger", "sandvic", "makarna", "tatli", "baklava", "dondurma"),
            phrases = setOf("fast food", "yeme icme", "tas ocag")
        ),
        MatchRule(
            kind = TransactionIconKind.MARKET,
            wordPrefixes = setOf("market", "supermarket", "hipermarket", "bakkal", "manav", "pazar", "kasap", "sarkuteri", "kuruyemis", "atistirmalik", "gida", "poset", "ambalaj")
        ),
        MatchRule(
            kind = TransactionIconKind.HEALTH,
            wholeWords = setOf("dis", "disci", "hekim"),
            wordPrefixes = setOf("saglik", "hastane", "muayene", "doktor", "klinik", "ortodonti", "gozluk", "optik", "tahlil", "laboratuvar", "ameliyat", "medikal"),
            phrases = setOf("dis saglig", "fizik tedavi", "saglik sigorta")
        ),
        MatchRule(
            kind = TransactionIconKind.INCOME,
            wholeWords = setOf("prim", "iade"),
            wordPrefixes = setOf("maas", "gelir", "freelance", "ikramiye", "mesai", "nobet", "cashback", "temettu"),
            phrases = setOf("ek gelir", "ek is")
        ),
        MatchRule(
            kind = TransactionIconKind.HOME,
            wholeWords = setOf("ev", "evi", "kira", "kirasi", "kiralik"),
            wordPrefixes = setOf("aidat", "konut", "apartman", "emlak"),
            phrases = setOf("ev bakim", "ev yasam")
        ),
        MatchRule(
            kind = TransactionIconKind.CARD,
            wholeWords = setOf("eft", "bes", "kmh", "kart", "karti", "kartlar"),
            wordPrefixes = setOf("ekstre", "banka", "havale", "komisyon", "masraf", "kesinti", "sigorta"),
            phrases = setOf("kredi kart", "ek hesap", "hesap isletim")
        ),
        MatchRule(
            kind = TransactionIconKind.DEBT_GOLD,
            wholeWords = setOf("gram", "dolar", "euro", "usd", "eur"),
            wordPrefixes = setOf("borc", "taksit", "kredi", "altin", "ceyrek", "doviz", "yatirim", "birikim", "elden")
        ),
        MatchRule(
            kind = TransactionIconKind.ELECTRICITY,
            wordPrefixes = setOf("fatura")
        ),
        MatchRule(
            kind = TransactionIconKind.SHOPPING,
            wordPrefixes = setOf("alisveris", "hediye", "cicek", "magaza", "kargo")
        )
    )

    fun resolve(
        category: String,
        title: String = "",
        merchant: String = "",
        isIncome: Boolean = false
    ): TransactionIconKind {
        val catNorm = normalize(category)
        val catKey = collapseTokens(catNorm)
        val isGenericCategory = catKey in GENERIC_CATEGORIES
        val umbrellaFallback = UMBRELLA_CATEGORY_FALLBACKS[catKey]

        if (!isGenericCategory && umbrellaFallback == null) {
            matchText(catNorm)?.let { return it }
        }

        val combinedDetails = listOf(title, merchant)
            .filter { it.isNotBlank() }
            .joinToString(" ")
        if (combinedDetails.isNotBlank()) {
            matchText(normalize(combinedDetails))?.let { return it }
        }

        if (umbrellaFallback != null) {
            return umbrellaFallback
        }

        if (isIncome) {
            return TransactionIconKind.INCOME
        }

        return TransactionIconKind.DEFAULT
    }

    internal fun normalize(text: String): String {
        val lowered = text.trim().lowercase(TR_LOCALE)
        val sb = StringBuilder(lowered.length)
        for (ch in lowered) {
            when (ch) {
                'ç' -> sb.append('c')
                'ğ' -> sb.append('g')
                'ı' -> sb.append('i')
                'ö' -> sb.append('o')
                'ş' -> sb.append('s')
                'ü' -> sb.append('u')
                '\u0307' -> Unit
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun tokenize(normalized: String): List<String> =
        TOKEN_SPLIT_REGEX.split(normalized).filter { it.isNotEmpty() }

    private fun collapseTokens(normalized: String): String =
        tokenize(normalized).joinToString(" ")

    private fun matchText(normalized: String): TransactionIconKind? {
        if (normalized.isEmpty()) return null
        val tokens = tokenize(normalized)
        if (tokens.isEmpty()) return null
        val tokenSet = tokens.toHashSet()
        val spaced = " ${tokens.joinToString(" ")} "

        for (rule in RULES) {
            if (rule.wholeWords.isNotEmpty() && rule.wholeWords.any { it in tokenSet }) {
                return rule.kind
            }
            if (rule.wordPrefixes.isNotEmpty() && tokens.any { tok -> rule.wordPrefixes.any { pref -> tok.startsWith(pref) } }) {
                return rule.kind
            }
            if (rule.phrases.isNotEmpty() && rule.phrases.any { phrase -> spaced.contains(" $phrase") }) {
                return rule.kind
            }
        }
        return null
    }
}
