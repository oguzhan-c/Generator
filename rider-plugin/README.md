# canfxgen Rider eklentisi

CanFx çözümünde sağ tık (Solution Explorer ya da editör) → **CanFx** alt menüsü; dosyaya göre yalnızca uygun eylemler görünür:

| Eylem | Nerede | canfxgen |
| --- | --- | --- |
| Add → **CanFx Entity** | Domain projesi (klasör ya da dosya) | `generate entity <Ad> --folder <klasör>` |
| **Generate CRUD** | Entity dosyası | `crud` |
| **Fake Data** | Entity dosyası | `generate fake-data` (kayıt sayısı, tohum, alan başına tür; örnek kayıt önizlemesi; HasData) |
| **Mechanisms** | İstek dosyası, entity ya da `Features/{Özellik}` klasörü | `mechanisms` ile mevcut durum (açık / kapalı / karışık), değişenler `enable` / `disable` (önizlemeli) |
| **Rate Limit** | İstek dosyası ya da controller (imleç bir action'daysa o action) | `rate-limit` (önizlemeli) |
| **Database** | Çözümün herhangi bir yeri | `database postgres \| sqlserver` (5 dosyadaki hazır yorumlar açılır, diğeri kapanır; başka veritabanı elle) |
| **Migrations** → Add Migration / Update Database / Remove Last Migration | Çözümün herhangi bir yeri | `migration add` / `update` / `remove` (Persistence + WebAPI kendiliğinden; ilk migration'da StartupMode = Migrate seçeneği) |
| **Features** | Çözümün herhangi bir yeri | `add` / `remove feature` (önizlemeli) |
| **Report for {Entity}** | Entity dosyası (yalnızca projede raporlama açıksa) | Adım adım Report Wizard (tür, sütunlar, gruplama, toplamlar, stil; canlı önizleme) → `generate report-source --report-file` (önizlemeli): satır tipi + `AddSource` + hazır rapor, tasarımcıda açılır |

**Rapor tasarımcısı:** `.cfxreport` dosyası açılınca **Designer** sekmesi gelir (JSON **Text** sekmesinde kalır).

- Solda veri kaynağının alanları (`[ReportSource]` ile işaretli satır tipi, `report schema`) ve araç kutusu: tuvale sürükle
  ya da çift tıkla (seçili banda eklenir).
- Tuvalde: seç, taşı, sağ alt köşeden boyutlandır (1 mm ızgara, Alt ile 0,1 mm), bant yüksekliği için bandın alt kenarı,
  ok tuşları (Shift: 5 mm, Alt: 0,1 mm), Sil, Cmd/Ctrl+D çoğalt, sağ tık menüsü, metne çift tık.
- Expression Editor: metne çift tık ya da özellikteki "…" düğmesi (alanlar, fonksiyonlar, toplamalar, parametreler).
- Smart tag (seçili öğenin sağ üst köşesi): Summary, Format, Can Grow, Word Wrap, Visible When; tabloda satır/sütun ekle.
- Field List'te birden çok alan seçip bırak: tablo oluşur; başlık bandına bırakılırsa sütun başlıkları.
- Kes / kopyala / yapıştır (Cmd/Ctrl+X/C/V), geri al / yinele düğmeleri; yüzeyde sağ tık: Insert Band, Delete Band.
- Styles… (araç çubuğu): adlı biçimler. Smart tag → Formatting Rules…: koşullu biçim (ör. `RowNumber() % 2 = 0`).
- Translations… (araç çubuğu): rapordaki metinler × diller tablosu. Report Explorer'da Styles düğümü.
- Chart öğesi (Toolbox): tür, kategori ifadesi, seriler (`Sum([amount]) as Tutar; Count()`); smart tag'de tür ve kategori.
- Yazı tipi: rapor `Font family`, biçim ve öğede `Font family`; önizleme projedeki `Fonts` klasörünü kullanır.
- Preview Excel: sahte veriyle .xlsx (sistemin uygulamasında açılır).
- Sağda seçime göre özellikler: öğe; bant (ve grup bandıysa grubun ifadesi, sırası); seçim yoksa rapor ve sayfa.
- Araç çubuğu: Preview (sahte veriyle HTML, IDE içinde), Preview PDF, Validate, Bands (bant ve grup ekle/kaldır), yakınlaştır.
- Her değişiklik dosyaya geri alınabilir tek adım olarak yazılır (Cmd/Ctrl+Z); denetim kendiliğinden çalışır, hatalar altta.

Var olan dosyaları değiştiren eylemler önce değişiklikleri (+/− satır farkı ve uyarılar) gösterir; **Apply** ile uygulanır.

Eklenti yalnızca arayüzdür: kodu `canfxgen` komut satırı aracı üretir (`--json` ile çağrılır). Önce aracı kur:

```bash
dotnet tool install -g CanFx.Generator      # nuget.org (yerel sürüm için: build/pack-local.sh --install)
```

Araç PATH'te ya da `~/.dotnet/tools` altında değilse Settings → Tools → CanFx Generator'da komutu yaz
(kaynak koddan: `dotnet run --project /yol/Generator/src/CanFx.Generator --`).

## Derleme

Gerekenler: JDK 21 ve (yalnızca ilk sefer, wrapper oluşturmak için) Gradle 9.

```bash
brew install openjdk@21 gradle
export JAVA_HOME="$(brew --prefix openjdk@21)/libexec/openjdk.jdk/Contents/Home"

cd rider-plugin
gradle wrapper --gradle-version 9.1.0     # bir kez; gradlew dosyaları commit'lenir
./gradlew buildPlugin                     # → build/distributions/canfxgen-rider-<pluginVersion>.zip
```

`gradle.properties` içindeki `platformVersion` yüklü Rider'ın ana sürümü olmalı (Rider → About).
İlk derleme Rider SDK'sını indirir (birkaç GB, bir kez).

Kurulum: Rider → Settings → Plugins → ⚙ → **Install Plugin from Disk...** → zip dosyası → Rider'ı yeniden başlat.

## Yayın (JetBrains Marketplace)

Eklentinin sürümü Generator'ınkiyle aynıdır; `v*` etiketinde CI (`rider-plugin` işi) derleyip Marketplace'e gönderir.

**İlk sürüm elle yüklenir** (Marketplace kuralı): `./gradlew buildPlugin` → plugins.jetbrains.com → profil → **Upload
plugin** → `build/distributions/canfxgen-rider-<sürüm>.zip`, lisans: MIT
(`https://github.com/oguzhan-c/Generator/blob/main/LICENSE`). JetBrains ilk sürümü elle inceler (birkaç iş günü).

**Sonraki sürümler için GitHub secret'ları** (Settings → Secrets and variables → Actions):

| Secret | Değer |
|---|---|
| `JETBRAINS_MARKETPLACE_TOKEN` | plugins.jetbrains.com → profil → My Tokens → yeni token |
| `JETBRAINS_CERTIFICATE_CHAIN` | `base64 -i chain.crt` (isteğe bağlı, imza) |
| `JETBRAINS_PRIVATE_KEY` | `base64 -i private.pem` (isteğe bağlı) |
| `JETBRAINS_PRIVATE_KEY_PASSWORD` | anahtarın parolası (isteğe bağlı) |

İmza anahtarı (bir kez; dosyaları repoya koyma, güvenli bir yerde sakla):

```bash
openssl genpkey -aes-256-cbc -algorithm RSA -out private_encrypted.pem -pkeyopt rsa_keygen_bits:4096
openssl rsa -in private_encrypted.pem -out private.pem
openssl req -key private.pem -new -x509 -days 3650 -out chain.crt
```

İmza secret'ları yoksa eklenti imzasız gönderilir (Marketplace yine kendisi imzalar; kurulumda uyarı çıkabilir).

