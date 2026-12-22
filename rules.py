import re
from datetime import date as _date
from decimal import ROUND_HALF_UP, Decimal
from typing import Any, Dict, List, Optional, Tuple

# 10 Color-Coded Main Category Groups (Google Play: Wallet, Bluecoins, Spendee, Money Manager benchmark)
CATEGORY_GROUPS: List[Dict[str, Any]] = [
    {
        "id": "grp_food",
        "name": "Gıda & Market",
        "icon": "🟢",
        "color": "#059669",
        "subcategories": [
            "Market",
            "Poşet & Ambalaj",
            "Fırın & Unlu Mamul",
            "Manav & Pazar",
            "Kasap & Şarküteri",
            "Su & İçecek",
            "Atıştırmalık & Kuruyemiş",
        ],
    },
    {
        "id": "grp_dining",
        "name": "Dışarıda Yeme & Kafe",
        "icon": "🟠",
        "color": "#EA580C",
        "subcategories": [
            "Yeme & İçme",
            "Restoran & Lokanta",
            "Fast Food & Döner",
            "Kafe & Kahve",
            "Online Yemek Siparişi",
            "İş Yeri Öğle Yemeği",
        ],
    },
    {
        "id": "grp_home",
        "name": "Ev, Faturalar & Aidat",
        "icon": "🔵",
        "color": "#0891B2",
        "subcategories": [
            "Fatura",
            "Elektrik Faturası",
            "Doğalgaz Faturası",
            "Su Faturası",
            "Ev İnterneti",
            "Bina Aidatı",
            "Kira & Konut Kredisi",
            "Ev & Yaşam",
            "Ev Bakım & Tadilat",
            "Temizlik & Züccaciye",
        ],
    },
    {
        "id": "grp_transport",
        "name": "Araç & Ulaşım",
        "icon": "🟡",
        "color": "#D97706",
        "subcategories": [
            "Akaryakıt & Ulaşım",
            "Akaryakıt (Benzin/Motorin/LPG)",
            "Araç Bakım & Servis",
            "Sigorta, Kasko & MTV",
            "Otopark, HGS & OGS",
            "Şehir İçi Ulaşım & Taksi",
            "Şehirlerarası Bilet & Uçak",
        ],
    },
    {
        "id": "grp_personal",
        "name": "Kişisel Bakım & Giyim",
        "icon": "🟣",
        "color": "#7C3AED",
        "subcategories": [
            "Giyim & Kişisel Bakım",
            "Giyim & Ayakkabı",
            "Kozmetik & Kişisel Bakım",
            "Berber & Kuaför",
            "Aksesuar & Çanta",
            "Kuru Temizleme & Terzi",
        ],
    },
    {
        "id": "grp_health",
        "name": "Sağlık & Medikal",
        "icon": "🔴",
        "color": "#E11D48",
        "subcategories": [
            "Sağlık",
            "Eczane & İlaç",
            "Hastane & Muayene",
            "Diş Sağlığı",
            "Gözlük & Optik",
            "Vitamin & Takviye",
            "Özel Sağlık Sigortası",
        ],
    },
    {
        "id": "grp_social",
        "name": "Sosyal, Eğlence & Tatil",
        "icon": "🩷",
        "color": "#DB2777",
        "subcategories": [
            "Abonelik",
            "Dijital Abonelikler",
            "Sinema, Konser & Etkinlik",
            "Hobi & Spor Salonu",
            "Tatil, Otel & Seyahat",
            "Hediye & Çiçek",
        ],
    },
    {
        "id": "grp_tech",
        "name": "İletişim, Teknoloji & Eğitim",
        "icon": "🔷",
        "color": "#4F46E5",
        "subcategories": [
            "Vodafone Cep Faturası",
            "Elektronik, Telefon & PC",
            "Yazılım, Uygulama & Bulut",
            "Kitap, Kırtasiye & Eğitim",
        ],
    },
    {
        "id": "grp_finance",
        "name": "Özel Siciller & Finans",
        "icon": "🟤",
        "color": "#92400E",
        "subcategories": [
            "Taş Ocağı Yemek Parası",
            "Banka Masrafı, EFT & Vergi",
            "Kart Aidatı & Faiz",
            "Bağış, Zekat & Sadaka",
            "Resmi Evrak & Noter",
        ],
    },
    {
        "id": "grp_other",
        "name": "Aile, Evcil Hayvan & Diğer",
        "icon": "⚫",
        "color": "#475569",
        "subcategories": [
            "Çocuk, Okul & Oyuncak",
            "Evcil Hayvan & Veteriner",
            "Aile Desteği & Harçlık",
            "Diğer",
        ],
    },
]

DEFAULT_EXPENSE_CATEGORIES: List[str] = [
    sub for grp in CATEGORY_GROUPS for sub in grp["subcategories"]
]

# Fast lookup: subcategory -> group dict
_SUBCAT_TO_GROUP: Dict[str, Dict[str, Any]] = {}
for _grp in CATEGORY_GROUPS:
    for _sub in _grp["subcategories"]:
        _SUBCAT_TO_GROUP[_sub.lower()] = _grp


def get_category_group_info(category_name: str, is_vodafone: bool = False) -> Dict[str, Any]:
    """Returns the parent color-coded group metadata for any expense category."""
    if is_vodafone:
        return CATEGORY_GROUPS[7]  # İletişim, Teknoloji & Eğitim (#4F46E5)
    key = (category_name or "").strip().lower()
    if key in _SUBCAT_TO_GROUP:
        return _SUBCAT_TO_GROUP[key]
    for grp in CATEGORY_GROUPS:
        if any(kw in key for kw in [s.lower() for s in grp["subcategories"]]):
            return grp
    return CATEGORY_GROUPS[-1]


CATEGORY_KEYWORDS = {
    "Poşet & Ambalaj": [
        "poşet", "poset", "plastik poşet", "alışveriş poşeti", "bez çanta", "torba"
    ],
    "Market": [
        "süt", "ekmek", "peynir", "yoğurt", "yumurta", "zeytin", "yağ", "tereyağ",
        "şeker", "çay", "kahve", "makarna", "pirinç", "bulgur", "un", "et", "tavuk",
        "kıyma", "sucuk", "salam", "bisküvi", "çikolata", "cips", "su ", "maden suyu",
        "kola", "meyve", "sebze", "domates", "biber", "patates", "soğan", "elma",
        "muz", "deterjan", "şampuan", "sabun", "peçete", "kağıt havlu", "tuvalet kağıdı",
        "bim", "a101", "şok", "migros", "carrefour", "file", "tarım kredi", "market", "gıda"
    ],
    "Fatura": [
        "elektrik", "su faturası", "doğalgaz", "dogalgaz", "igdaş", "iski", "aski",
        "enerjisa", "ck boğaziçi", "turkcell", "vodafone", "türk telekom", "turk telekom",
        "aidat", "fatura"
    ],
    "Abonelik": [
        "netflix", "spotify", "youtube", "icloud", "google one", "amazon prime",
        "exxen", "blutv", "gain", "chatgpt", "openai", "abonelik", "disney"
    ],
    "Akaryakıt & Ulaşım": [
        "opet", "shell", "bp", "petrol ofisi", "aytemiz", "total", "akaryakıt",
        "benzin", "motorin", "lpg", "istanbulkart", "bilet", "taksi", "uber",
        "martı", "otopark", "hgs", "ogs"
    ],
    "Yeme & İçme": [
        "restoran", "restaurant", "cafe", "kafe", "kahve dünyası", "starbucks",
        "burger", "pizza", "kebap", "döner", "lahmacun", "yemeksepeti", "getiryemek",
        "trendyol yemek", "pastane", "fırın", "lokanta"
    ],
    "Sağlık": [
        "eczane", "hastane", "klinik", "muayene", "ilaç", "vitamin", "diş", "optik", "medikal"
    ],
    "Giyim & Kişisel Bakım": [
        "lc waikiki", "lcw", "defacto", "koton", "mavi", "zara", "h&m", "boyner",
        "ayakkabı", "flo", "gratis", "watsons", "rossmann", "kozmetik", "kuaför", "berber", "colgate"
    ],
    "Ev & Yaşam": [
        "ikea", "koçtaş", "tekzen", "bauhaus", "english home", "madame coco",
        "karaca", "mobilya", "hırdavat", "züccaciye"
    ]
}

KNOWN_MERCHANTS = [
    ("BİM BİRLEŞİK MAĞAZALAR", "BİM", "#BİM"),
    ("BİM", "BİM", "#BİM"),
    ("BIM ", "BİM", "#BİM"),
    ("A101 YENİ MAĞAZACILIK", "A101", "#A101"),
    ("A101 YENI MAGAZACILIK", "A101", "#A101"),
    ("MABAZAĞILIK", "A101", "#A101"),
    ("MAGAZACILIK", "A101", "#A101"),
    ("AL01", "A101", "#A101"),
    ("A101", "A101", "#A101"),
    ("a101.com.tr", "A101", "#A101"),
    ("ŞOK MARKETLER", "ŞOK", "#ŞOK"),
    ("SOK MARKETLER", "ŞOK", "#ŞOK"),
    ("ŞOK", "ŞOK", "#ŞOK"),
    ("MİGROS", "Migros", "#MİGROS"),
    ("MIGROS", "Migros", "#MİGROS"),
    ("CARREFOURSA", "CarrefourSA", "#CARREFOURSA"),
    ("FİLE MARKET", "File Market", "#FİLE"),
    ("FILE MARKET", "File Market", "#FİLE"),
    ("TARIM KREDİ", "Tarım Kredi", "#TARIM_KREDİ"),
    ("OPET", "Opet", "#OPET"),
    ("SHELL", "Shell", "#SHELL"),
    ("PETROL OFİSİ", "Petrol Ofisi", "#PETROL_OFİSİ"),
    ("STARBUCKS", "Starbucks", "#STARBUCKS"),
    ("LC WAİKİKİ", "LC Waikiki", "#LCW"),
    ("GRATIS", "Gratis", "#GRATİS"),
    ("WATSONS", "Watsons", "#WATSONS"),
    ("TRENDYOL", "Trendyol", "#TRENDYOL"),
    ("HEPSİBURADA", "Hepsiburada", "#HEPSİBURADA"),
    ("GETİR", "Getir", "#GETİR"),
    ("VODAFONE", "Vodafone", "#VODAFONE"),
    ("ENERJİSA", "Enerjisa Elektrik", "#FATURA_EV"),
    ("İGDAŞ", "İGDAŞ Doğalgaz", "#FATURA_EV"),
    ("İSKİ", "İSKİ Su", "#FATURA_EV"),
    ("TÜRK TELEKOM", "Türk Telekom", "#FATURA_EV"),
    ("TURKNET", "TurkNet İnternet", "#FATURA_EV"),
    ("SUPERONLINE", "Superonline İnternet", "#FATURA_EV"),
]


def normalize_merchant_tag(merchant: str) -> str:
    """Normalizes a merchant name into a clean hashtag like #A101, #BİM, #MİGROS."""
    if not merchant:
        return "#GENEL"
    upper = merchant.upper().strip()
    if upper.startswith("#"):
        return upper
    for kw, _, tag in KNOWN_MERCHANTS:
        if kw.upper() in upper:
            return tag
    first_word = re.sub(r"[^\wÇĞİÖŞÜçğıöşü]", "", upper.split()[0])
    return f"#{first_word}" if first_word else "#GENEL"


def detect_category(item_name: str, merchant: str = "") -> Tuple[str, bool]:
    """Determines category and whether the item is a shopping bag (poşet)."""
    text_lower = f"{item_name} {merchant}".lower()
    item_lower = item_name.lower()

    for bag_kw in CATEGORY_KEYWORDS["Poşet & Ambalaj"]:
        if bag_kw in item_lower:
            return "Poşet & Ambalaj", True

    for cat, keywords in CATEGORY_KEYWORDS.items():
        if cat == "Poşet & Ambalaj":
            continue
        for kw in keywords:
            if kw in item_lower:
                return cat, False

    for cat, keywords in CATEGORY_KEYWORDS.items():
        for kw in keywords:
            if kw in text_lower:
                return cat, False

    return "Market" if any(m in text_lower for m in ["market", "bim", "a101", "şok", "migros"]) else "Diğer", False


def is_cash_or_debit_payment(payment_method: str) -> bool:
    """Returns True if payment immediately reduces cash/bank account balance (not a credit card)."""
    pm = (payment_method or "").lower()
    if any(k in pm for k in ["kredi kart", "kartı", "card", "bonus", "world", "maximum", "axess", "paraf", "bankkart kredi"]):
        if "banka kart" in pm or "debit" in pm or "hesap kart" in pm:
            return True
        return False
    if any(k in pm for k in ["nakit", "banka", "havale", "eft", "hesap", "iban", "debit", "peşin nakit"]):
        return True
    return False


# Ev faturası sayılan kategoriler (Android "Ev Faturası" formu türü kategori olarak gönderir).
HOME_BILL_CATEGORIES = {
    "Fatura", "Elektrik Faturası", "Doğalgaz Faturası", "Su Faturası", "Ev İnterneti", "Ev İnterneti Faturası",
}


def is_bill_expense(e: Dict[str, Any]) -> bool:
    return bool(e.get("bill_subtype")) or e.get("category") in HOME_BILL_CATEGORIES


def enforce_bill_and_special_rules(e: Dict[str, Any]) -> Dict[str, Any]:
    """
    Centralized business rules for Defterdar v3.1:
    1. Vodafone Cep Faturası -> ALWAYS 'sahsi' (locked), category 'Fatura', tag '#VODAFONE'.
    2. All other Fatura (Ev Faturaları & Aidat) -> ALWAYS 'ortak' (locked).
    3. Taş Ocağı Yemek Parası -> ALWAYS 'sahsi' (locked).
    4. Poşet -> 'Poşet & Ambalaj' + is_bag=True.
       (3 ve 4, `category_by_user` işaretli kayıtta kategoriyi değiştirmez.)
    5. Attaches parent color-coded group metadata (`group_id`, `group_name`, `group_color`, `group_icon`).
    """
    combined = f"{e.get('merchant', '')} {e.get('item_name', '')}".lower()
    is_bag = bool(e.get("is_bag") or "poşet" in combined or "poset" in combined or e.get("category") == "Poşet & Ambalaj")
    is_tas = bool(
        e.get("is_tas_ocagi")
        or e.get("category") == "Taş Ocağı Yemek Parası"
        or "taş ocağı" in combined
        or "tas ocagi" in combined
    )
    if e.get("category_by_user"):
        # Kullanıcı düzenlemede kategori seçti: işaretler isimden/eski kayıttan değil, kategoriden gelir
        is_bag = e.get("category") == "Poşet & Ambalaj"
        is_tas = e.get("category") == "Taş Ocağı Yemek Parası"
    is_vodafone = "vodafone" in combined or e.get("merchant_tag") == "#VODAFONE"
    is_fatura = e.get("category") in HOME_BILL_CATEGORIES or is_vodafone

    e["is_bag"] = is_bag
    e["is_tas_ocagi"] = is_tas
    if not e.get("merchant_tag"):
        e["merchant_tag"] = normalize_merchant_tag(e.get("merchant", ""))
    if not e.get("paid_by"):
        e["paid_by"] = "user_1"

    if is_vodafone:
        e["category"] = "Fatura"
        e["merchant"] = "Vodafone"
        e["merchant_tag"] = "#VODAFONE"
        e["expense_scope"] = "sahsi"
        e["bill_subtype"] = "vodafone_sahsi"
        e["lock_scope"] = True
    elif is_fatura:
        # Elektrik/Su gibi alt tür kategorisi korunur; yalnızca boşsa genel "Fatura"
        e["category"] = e.get("category") or "Fatura"
        e["expense_scope"] = "ortak"
        e["bill_subtype"] = "ev_ortak"
        e["lock_scope"] = True
    elif is_tas:
        e["category"] = "Taş Ocağı Yemek Parası"
        e["expense_scope"] = "sahsi"
        e["lock_scope"] = True
    else:
        if is_bag and e.get("category") in ("Market", "Diğer", ""):
            e["category"] = "Poşet & Ambalaj"
        e["lock_scope"] = False
        if e.get("expense_scope") not in ("ortak", "sahsi"):
            e["expense_scope"] = "ortak"

    grp = get_category_group_info(e.get("category", "Diğer"), is_vodafone=is_vodafone)
    e["group_id"] = grp["id"]
    e["group_name"] = grp["name"]
    e["group_color"] = grp["color"]
    e["group_icon"] = grp["icon"]

    return e


def line_total(quantity: float, unit_price: float) -> float:
    """Miktar × birim fiyat, kuruşa yarım yukarı yuvarlanır (1,5 × 12,35 = 18,525 -> 18,53).

    float çarpımı yarım kuruşu bazen aşağı atar; fiş ve terazi ise yukarı yuvarlar.
    """
    exact = Decimal(str(quantity)) * Decimal(str(unit_price))
    return float(exact.quantize(Decimal("0.01"), rounding=ROUND_HALF_UP))


_DATE_PART_RE = re.compile(r"^(\d{4})-(\d{1,2})-(\d{1,2})$")
_DATED_LEDGER_KEYS = ("expenses", "incomes", "bank_deductions", "settlements", "receipts")


def normalize_iso_date(value: Any) -> Optional[str]:
    """Tarihi tek biçime (YYYY-MM-DD) çevirir; geçersizse None.

    "2026-12-5" -> "2026-12-05"; "2026-12-14T10:00:00" / "2026-12-14 10:00" -> "2026-12-14".
    """
    if not isinstance(value, str):
        return None
    head = re.split(r"[T ]", value.strip(), maxsplit=1)[0]
    m = _DATE_PART_RE.match(head)
    if not m:
        return None
    try:
        return _date(int(m.group(1)), int(m.group(2)), int(m.group(3))).isoformat()
    except ValueError:
        return None


def normalize_ledger_dates(ledger: Dict[str, Any]) -> None:
    """Eski/gevşek kayıtlardaki tarihleri YYYY-MM-DD'ye düzeltir (yerinde). Geçersizlere dokunmaz."""
    for key in _DATED_LEDGER_KEYS:
        for rec in ledger.get(key, []) or []:
            if not isinstance(rec, dict):
                continue
            raw = rec.get("date")
            if isinstance(raw, str) and raw:
                fixed = normalize_iso_date(raw)
                if fixed and fixed != raw:
                    rec["date"] = fixed
