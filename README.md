<div align="center">

<img src="android/app/src/main/res/mipmap-xxxhdpi/ic_launcher.webp" alt="Defterdar uygulama ikonu" width="112" />

# Defterdar

**Kişisel ve ortak ev muhasebesi: fişleri kalem kalem işleyen, altın ve elden borçları izleyen FastAPI sunucusu ile yerel Android uygulaması.**

![Python](https://img.shields.io/badge/Python-3.12-3776AB?logo=python&logoColor=white)
![FastAPI](https://img.shields.io/badge/FastAPI-0.165.0-009688?logo=fastapi&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-2.3.20-7F52FF?logo=kotlin&logoColor=white)
![Jetpack Compose](https://img.shields.io/badge/Jetpack-Compose-4285F4?logo=jetpackcompose&logoColor=white)
![Android](https://img.shields.io/badge/Android-7.0%2B-3DDC84?logo=android&logoColor=white)
![Sürüm](https://img.shields.io/badge/s%C3%BCr%C3%BCm-v101.26-1F2A44)

</div>

---

## Genel Bakış

Defterdar; gelirleri, banka kesintilerini, kredi kartı borçlarını, market fişlerini (alışveriş poşetine kadar) ve altın borcu dahil elden alınan borçları tek defterde toplar. Evini ikinci bir kişiyle paylaşan kullanıcılar için her harcama **Ortak (ev)** veya **Şahsi** olarak ayrılır.

Sistem iki parçadan oluşur:

- **Sunucu:** Kendi makinenizde çalışan bir REST API. Veriler `data/defterdar.json` dosyasında tutulur; ayrı bir veritabanı gerekmez.
- **Android uygulaması:** Sistemin tek kullanıcı arayüzü. Web arayüzü yoktur.

<!-- Ekran görüntüsü buraya eklenecek -->

## Özellikler

### Harcama ve fiş
- Fiş fotoğrafı (JPG, PNG, WEBP) veya PDF yükleme; Türkçe OCR ile kalemleri ayıklama
- Fotoğrafı otomatik kırpma ve döndürme
- Kaydetmeden önce satır düzenleme, silme ve eksik satır ekleme; fiş toplamı uyuşmazlığı uyarısı
- Poşetlerin ayrı sayılması ve market etiketleri (`#BİM`, `#A101` vb.)
- Elle harcama girişi, arama, filtreleme ve fiş fotoğrafını görüntüleme
- Özelleştirilebilir kategoriler (ekleme, sıralama, gizleme)

### Gelir, borç ve fatura
- Maaş (brüt, kesinti, net), ek gelirler ve banka kesintileri
- Kredi kartı borçları ve ödemeleri
- Elden borçlar: TL, döviz ve altın; güncel kurla TL karşılığı
- Altın ve döviz kurlarını elle girme veya canlı piyasadan çekme
- Ev faturaları, cep telefonu faturası ve bina aidatı takibi

### Planlama ve raporlama
- Başlangıç günü 1–31 arasında seçilebilen hesap dönemi (varsayılan: ayın 15'i)
- Bütçe limitleri, tekrarlayan işlemler ve tasarruf hedefleri
- Kategori dağılımı ve günlük harcama grafikleri
- Dönem karnesini PDF veya CSV olarak paylaşma
- Dönem kapanışı arşivi

### Ortak kullanım ve güvenlik
- İkinci kullanıcı desteği (varsayılan olarak kapalı) ve ortak ev mahsuplaşması
- PIN kilidi, biyometrik hızlı açılış, otomatik kilitlenme ve gizli mod
- Fatura ve aidat gibi kalemlerde Ortak/Şahsi kapsamını kilitleyen kural motoru (ayardan kapatılabilir)

### Android deneyimi
- Aydınlık, koyu ve sistem teması
- Ağ yokken salt okunur önizleme ve harcama kuyruğu
- Net bakiye ve hızlı ekleme kısayollu ana ekran widget'ı
- Uygulama içi güncelleme: arka planda sürüm kontrolü, bildirim, APK indirme ve kurulum

### Yedekleme
- Günlük otomatik yerel yedek
- Ayarları JSON olarak dışa/içe aktarma ve varsayılanlara sıfırlama

Defter dosyası bozulursa veya yedekleri dururken kaybolursa API `503` ile yazma işlemlerini durdurur. `GET /api/recovery` yalnızca doğrulamadan geçen, geri yüklenebilir günlük yedekleri listeler; `POST /api/recovery/restore` isteğinde `backup_name` ve yedekteki 1. kullanıcının PIN'i gönderilerek doğrulanmış yedek geri yüklenebilir. Geri yükleme öncesi bozuk dosya da ayrı bir kurtarma kopyası olarak saklanır ve oturumlar kapatılır. O günün yedeği bozuksa sonraki kayıtta kenara alınıp sağlam defterden yeniden yazılır; yedek hiç yazılamazsa kayıt `503` ile reddedilir.

## Teknoloji Yığını ve Mimari

| Katman | Teknoloji |
|---|---|
| Sunucu | Python, FastAPI 0.165.0, Pydantic 2, Uvicorn |
| Fiş / PDF işleme | Tesseract (`pytesseract`, `tur` dil paketi), Pillow, pypdf, pdfplumber |
| Depolama | JSON dosyası (atomik yazma) |
| Android | Kotlin 2.3.20, Jetpack Compose (BOM 2026.03.01), Material 3, MVVM |
| Derleme | Android Gradle Plugin 9.0.1, Gradle 9.1.0, JDK 17 |
| CI/CD | GitHub Actions |

```mermaid
flowchart LR
    subgraph Telefon["Android uygulaması"]
        UI["Compose ekranları"] --> VM["DefterdarViewModel"]
        VM --> API["DefterdarApi"]
        VM --> OFF["Çevrimdışı önbellek ve kuyruk"]
    end

    subgraph Sunucu["FastAPI sunucusu"]
        APP["app.py"] --> ACC["accounting.py"]
        APP --> RULES["rules.py"]
        APP --> OCR["pdf_parser.py"]
        APP --> STORE["storage.py"]
        STORE --> DATA[("data/defterdar.json")]
        APP --> UP[("uploads/")]
    end

    API -- "REST, oturum çerezi" --> APP
    APP -- "yedekleme ve sürüm / APK" --> GH["GitHub"]
    APP -- "canlı kurlar" --> RATES["Kur servisleri"]
```

```text
defterdar/
├── app.py                  # REST uç noktaları, oturum, güncelleme vekili
├── accounting.py           # Dönem, bakiye ve özet hesapları
├── rules.py                # Kategori ve Ortak/Şahsi kuralları
├── pdf_parser.py           # PDF ve fiş OCR ayrıştırıcı
├── settings_schema.py      # Ayar şeması ve doğrulama
├── storage.py              # JSON okuma/yazma ve yedekler
├── test_*.py               # Sunucu birim testleri
├── tests/                  # Uçtan uca testler
├── data/                   # Defter ve yedekler
├── uploads/                # Yüklenen fiş dosyaları
├── android/                # Android uygulaması (Gradle projesi)
└── .github/workflows/      # APK derleme ve E2E iş akışları
```

## Kurulum

### Önkoşullar

| Bileşen | Gereken |
|---|---|
| Sunucu işletim sistemi | Linux / Unix benzeri (`app.py`, `pwd` modülünü kullanır) |
| Python | 3.12 (CI'da kullanılan sürüm) |
| Tesseract OCR | Türkçe (`tur`) dil paketiyle |
| Git | GitHub yedekleme için |
| JDK | 17 (yalnızca APK derlemek için) |
| Android SDK | `compileSdk` 36 (yalnızca APK derlemek için) |
| Telefon | Android 7.0 (API 24) veya üzeri |

### Sunucu

Debian/Ubuntu için Tesseract kurulumu:

```bash
sudo apt install tesseract-ocr tesseract-ocr-tur
```

```bash
gh repo clone lyldz/defterdar
cd defterdar
python3 -m venv .venv
.venv/bin/pip install -r requirements.txt
.venv/bin/uvicorn app:app --host 0.0.0.0 --port 8765
```

Geliştirme sırasında komuta `--reload` ekleyebilirsiniz. Sunucunun çalıştığını doğrulamak için:

```bash
curl http://localhost:8765/
# {"service":"Defterdar API","status":"ok"}
```

> [!WARNING]
> Sunucu düz HTTP ile çalışır ve `--host 0.0.0.0` tüm ağ arayüzlerini dinler. İnternete doğrudan açmayın; yerel ağda veya Tailscale gibi özel bir ağda kullanın. İlk girişten sonra varsayılan PIN kodlarını (`storage.py` içinde tanımlıdır) mutlaka değiştirin.

PIN girişi varsayılan olarak beş hatalı denemeden sonra beş dakika kilitlenir. Eşik ve süre sunucu ortam değişkenleriyle ayarlanabilir: `PIN_LOGIN_MAX_ATTEMPTS` (1–100) ve `PIN_LOGIN_LOCKOUT_SECONDS` (1–86400).

### Android uygulaması

**Hazır APK:** Deponun GitHub Releases sayfasından son `defterdar-v*.apk` dosyasını indirip kurun.

**Kaynaktan derleme:**

```bash
cd android
./gradlew testDebugUnitTest assembleDebug
```

Çıktı `android/app/build/outputs/apk/debug/` altına yazılır. İmzalı sürüm için aşağıdaki imza değişkenlerini tanımlayıp `./gradlew assembleRelease` çalıştırın.

> [!IMPORTANT]
> Mevcut kurulumun üzerine güncelleme yapılabilmesi için `applicationId` ve imza anahtarı değiştirilmemeli, her sürümde `versionCode` artırılmalıdır. Farklı anahtarla imzalanan APK (debug dahil) kurulu sürümün üzerine yüklenemez.

### Ortam değişkenleri

Tümü isteğe bağlıdır. Sunucu `.env` dosyasını kendiliğinden okumaz; değişkenleri kabukta veya servis tanımında verin.

**Sunucu**

| Değişken | Zorunlu mu? | Açıklama | Örnek Değer |
|---|---|---|---|
| `DEFTERDAR_GITHUB_REPO` | Hayır | Güncellemelerin alınacağı depo; yoksa `origin` adresinden bulunur | `owner/repo` |
| `DEFTERDAR_GITHUB_TOKEN` | Hayır | Özel depodan sürüm ve APK okumak için token; `GITHUB_TOKEN`, `GH_TOKEN` veya `gh auth login` da kullanılabilir | `your-github-token` |
| `GH_CONFIG_DIR` | Hayır | GitHub CLI yapılandırma klasörü | `/path/to/gh-config` |

**APK imzalama**

| Değişken | Zorunlu mu? | Açıklama | Örnek Değer |
|---|---|---|---|
| `DEFTERDAR_KEYSTORE_PATH` | İmzalı derlemede | Anahtar deposu dosyasının yolu | `/path/to/release.jks` |
| `DEFTERDAR_KEYSTORE_PASS` | İmzalı derlemede | Anahtar deposu parolası | `your-store-password` |
| `DEFTERDAR_KEY_ALIAS` | İmzalı derlemede | Anahtar takma adı | `your-key-alias` |
| `DEFTERDAR_KEY_PASS` | İmzalı derlemede | Anahtar parolası | `your-key-password` |

GitHub Actions'ta anahtar deposu `DEFTERDAR_KEYSTORE_B64` gizli değişkeninden (base64) çözülür.

## Kullanım ve Yapılandırma

### İlk bağlantı
1. Sunucuyu başlatın.
2. Uygulamanın PIN ekranında **Sunucu Bağlantısı** bölümüne kendi sunucu adresinizi yazın (ör. `http://your-server:8765`).
3. **Bağlantıyı Test Et** ile doğrulayıp PIN ile giriş yapın.

### Ekranlar

| Sekme | İçerik |
|---|---|
| **Bakiye** | Net bakiye, hedefler, analiz ve grafikler, dönem karnesi |
| **Harcamalar** | Fiş bazlı liste, arama, filtre ve düzenleme |
| **Ekle** | Fiş/PDF tarama, elle harcama, fatura, gelir ve borç girişi |
| **Faturalar** | Aidat ve aylık fatura dökümü |
| **Borçlar** | Elden/altın borçları, kredi kartları, kurlar, mahsuplaşma |

Ayarlar ekranına üst çubuktaki dişli simgesinden ulaşılır: kullanıcılar ve PIN'ler, tema, dönem başlangıcı, OCR seçenekleri, kategoriler ve yedekleme.

### GitHub yedekleme

**Private GitHub'a Yedekle** düğmesi `data/defterdar.json` ve `data/closings/` yollarını commit'leyip `origin` deposunun `main` dalına göndermek içindir. Depo herkese açıksa veya kopya `main` dalında değilse düğme hiçbir şey göndermeden hata verir. `data/` klasörü `.gitignore` içinde olduğundan düğme bu depoda çalışmaz; ayrı bir özel yedek deposu gerekir.

> [!CAUTION]
> Defter ve yüklenen fişler gerçek finansal veri içerir. Depoyu herkese açık yapmayın.

### Testler

```bash
# Sunucu birim testleri (tüm test_*.py dosyaları; CI de aynı komutu çalıştırır)
.venv/bin/python -m unittest discover -v -p "test_*.py"

# Android birim testleri
cd android && ./gradlew testDebugUnitTest
```

`tests/e2e_api_stress.py` veri ekleyip siler; yalnızca ayrı bir test sunucusuna karşı çalıştırın:

```bash
python3 tests/e2e_api_stress.py http://127.0.0.1:8799 <test-pin>
```

### Yayınlama

`.github/workflows/android.yml`, `main` dalına push, `v*` etiketi veya elle tetikleme ile testleri çalıştırır. İmza sırları tanımlıysa imzalı release APK derler ve `v*` etiketinde GitHub Release yayınlar; tanımlı değilse yalnızca debug APK derler, Release yayınlamaz. `.github/workflows/android-e2e.yml` ise API stres testini ve emülatör arayüz testini çalıştırır.

## Lisans

Lisans belirtilmemiş. Depoda bir `LICENSE` dosyası yoktur.
