# Değişiklik geçmişi

Bu dosya [Keep a Changelog](https://keepachangelog.com/tr-TR/1.1.0/) biçimindedir; sürümler
[Semantic Versioning](https://semver.org/lang/tr/)'e uyar. canfxgen (`CanFxGen`) ve proje şablonu
(`CanFx.Templates`) aynı sürümle yayınlanır; CanFx paketlerinin sürümünden bağımsızdır.

Yayın: `## [Unreleased]` altındakileri `## [x.y.z] - YYYY-AA-GG` başlığına taşı, `Directory.Build.props`'taki
`VersionPrefix`'i bir sonraki sürüme al, commit'le ve `vx.y.z` etiketini push et.

## [Unreleased]

## [0.9.0] - 2026-12-06

### Eklendi

- Şablon: raporlama seçiliyse web arayüzü hazır gelir: `app.MapCanReportingUi("/reporting")` (görüntüleyici, tasarımcı, pivot,
  gösterge paneli; giriş ister). CanFx 0.7.0 ve CanFx.Reporting 0.8.0.

- Rider: rapor tasarımcısı Türkçe açılabilir. Dil IDE'nin dilidir; IDE İngilizceyse sistemin dili kullanılır
  (`-Dcanfx.designer.locale=tr|en` ile elle seçilir). Çevirisi olmayan dilde arayüz İngilizce kalır.
- Şablon / canfxgen / Rider: `Kvkk` seçeneği (varsayılan açık): `CanFx.Kvkk` hatırlatıcısı. Uygulama Production'da açılırken
  gözden geçirilmemiş KVKK konularını log'a tek uyarı olarak yazar; davranışı değiştirmez, hukuki görüş değildir. Konular
  appsettings → `Kvkk:Acknowledged` ile kapatılır. Sonradan `canfxgen add feature kvkk` / `remove feature kvkk`.
- Şablon / canfxgen / Rider: `Captcha` seçeneği (Cloudflare Turnstile, hCaptcha, Google reCAPTCHA). Giriş, kayıt ve şifre
  sıfırlama uçlarına `[RequireCaptcha]` eklenir; `GET /api/auth/captcha` istemciye sağlayıcıyı, site anahtarını ve başlık
  adını verir; ayarlar appsettings → `Captcha` (kapalı gelir, canlıda `Captcha__Enabled=true` ve `Captcha__SecretKey`).
  Seçilmezse hiçbir kod üretilmez. Sonradan `canfxgen add feature captcha`.
- Şablon: `tests/{Ad}.Tests` test projesi (xUnit v3, örnek `Check` testleri) ve `global.json` (Microsoft Testing
  Platform); `dotnet test` çözümdeki testleri çalıştırır. `verify-templates.sh` üretilen çözümlerin testlerini de koşar.
- Rider: **Report for {Entity}...** ilişkili entity'ler varsa önce **Related Data** penceresini açar: her ilişki için alınacak
  alanlar seçilir (`--relations`), sihirbaz bu alanlarla birlikte açılır (sütun ya da grup yapılabilir).

- canfxgen: `generate report-source` ilişkileri EF Core modelinden (koddaki yabancı anahtarlardan) okur. `--relations auto` ya da
  `--relations Category,Supplier.Code` ilişkili entity'nin alanlarını satıra ekler (`CategoryId` → `CategoryName`; sorguda alt sorgu,
  SQL'e çevrilir). `--master Order` ana-detay kaynağı üretir: ananın görünen alanı ve tarihi satıra girer, `--report` ile oluşan
  rapor ana kayda göre gruplu kurulur. `--describe` çıktısında `relations`, `details` ve `groupField` vardır.
- canfxgen: `report auto` başlığı olmayan alanlara okunur ad verir (`UnitsInStock` → `Units in stock`).

- Rider (web tasarımcı): **Preview** sekmesi (`canfxgen report preview` çıktısı tasarımcının içinde), sihirbazda **şablon
  galerisi** (26 hazır rapor; eklentiyle gelen `canfx-designer/templates.js`) ve **ifade düzenleyici** (fonksiyon listesi
  `canfxgen report functions`'tan).

- Rider: **Report Wizard** DevExpress'teki gibi adım adım: rapor türü (Tablo / Gruplu / Özet), veri ve sütunlar (sıra, başlık),
  gruplama, toplamlar (Sum, Avg, Min, Max, Count), düzen ve renk takımı, başlık; sağda raporun canlı küçük önizlemesi.
  Entity'ye sağ tık → **Report for {Entity}...** artık bu sihirbazı açar (kaynak adı ve rapor dosyası adı da burada sorulur);
  tasarımcıdaki **Report Wizard** da aynı sihirbazı kullanır. Sütun genişlikleri türe göre orantılıdır (metin geniş, sayı ve
  tarih orta, evet/hayır dar); başlık satırı ve grup şeritleri seçilen renk takımıyla biçimlenir.
- canfxgen: `generate report-source --report-file <json>`: `--report` ile oluşturulan rapor dosyasının içeriği iskelet yerine
  verilen JSON'dur (sihirbazın raporu). İçerik yazılmadan önce okunur; bozuksa açık bir hata verir.

### Düzeltildi

- canfxgen `generate fake-data`: soft delete'li entity'lerde (FullAudited, `ISoftDeletable`) `HasData` satırlarına
  `IsDeleted = false` yazılır. Eksikken uygulama açılışta EF model doğrulamasında düşüyordu ("no value was provided for
  the required property 'IsDeleted'").
- Şablon CanFx 0.6.1 ile: PostgreSQL / SQL Server seçilen projelerde açılışta seed sırasında
  "'NpgsqlRetryingExecutionStrategy' does not support user-initiated transactions" hatası giderildi.

### Kaldırıldı

- Rider: eski (Swing) rapor tasarımcısı kaldırıldı; `.cfxreport` dosyaları yalnızca gömülü web tasarımcıda açılır
  (tarayıcı bileşeni kapalıysa düz JSON olarak).

## [0.8.0] - 2026-11-29

CanFx 0.6.0 ve CanFx.Reporting 0.7.0 (artık ayrı repo: github.com/oguzhan-c/Reporting) ile.

### Eklendi

- canfxgen: `generate report-source <Entity>`: entity'den rapor veri kaynağı. `Persistence/Reports/{Entity}ReportRow.cs`
  (`[ReportSource]` satır tipi; `Id` gizli, ondalıklar `N2`, denetimli entity'lerde `CreatedAt`; başlıklar `[ReportField]`)
  ve `PersistenceServiceRegistration`'a `reporting.AddSource(...)` (`// canfxgen:report-sources` işaretine; işareti olmayan
  eski projelerde raporlama kurulumunun altına, işaretiyle). `--name`, `--caption`, `--fields`, `--captions`, `--report <Ad>`
  (bu kaynaktan rapor dosyası), `--describe`, `--preview`. Raporlama kapalıysa ya da entity'nin DbSet'i yoksa açıklayıcı hata.
- Rider: entity'ye sağ tık → **CanFx → Report for {Entity}...** (yalnızca projede raporlama açıksa): kaynak adı, görünen
  ad, alanlar ve başlıkları, isteğe bağlı rapor dosyası; önizlemeden sonra rapor tasarımcıda açılır.
- Şablon: raporlamada `// canfxgen:report-sources` işareti (kaynak kayıtları buraya eklenir).
- canfxgen: `generate fake-data <Entity>`: entity'ye özel, tekrarlanabilir Türkçe sahte veri (CanFx.FakeData). Değerler
  üretim anında hesaplanır ve `Persistence/EntityConfigurations/FakeData/{Entity}FakeData.cs`'e sabit olarak yazılır;
  `{Entity}Configuration`'a `builder.HasData(...)` eklenir. Aynı ayarlar aynı dosyayı verir (migration boşuna değişmez);
  bir alanın türünü değiştirmek diğer alanları değiştirmez. Tür alan adından tahmin edilir, `--kinds` ile değiştirilir
  (`--kinds-list`). `{X}Id` ilişkileri (ya da navigation'ın adı + Id: `VariantId` + `ProductVariant Variant`) X'in sahte kayıtlarından seçilir; kendine bağlı alan (`ParentId`) boş kalır. Uzunluk sabitleri (`NameMaxLength`) ve
  benzersiz index'ler dikkate alınır. `--count`, `--seed`, `--start-id`, `--describe` (önizleme kayıtları), `--remove`.
- Rider: **Fake Data...** (entity): kayıt sayısı, tohum, alan başına tür; seçilen ayarlarla örnek kayıt önizlemesi.
- canfxgen: `report` komutları (Rider rapor tasarımcısının arka ucu): `schema` (`[ReportSource]` ile işaretli satır
  tipleri ve alanları, kod derlenmeden), `list` (.cfxreport dosyaları), `functions` (ifade fonksiyonları), `new <Ad>
  --source <kaynak>` (rapor iskeleti + projeye EmbeddedResource), `validate <dosya>` (çalışma zamanıyla aynı denetim,
  alt raporlar dahil), `preview <dosya>` (sahte veriyle HTML/PDF; `--count`, `--seed`, `--culture`, `--params`).
  `--lang` mesajların dilini seçer (Rider IDE'nin dilini verir).
- Rider: **rapor tasarımcısı**. `.cfxreport` dosyası "Designer" sekmesinde açılır (JSON "Text" sekmesinde). Yerleşim
  DevExpress son kullanıcı tasarımcısındaki gibi: üstte araç çubuğu (önizleme, PDF, denetim, bantlar, yakınlaştırma) ve
  biçimlendirme çubuğu (yazı boyutu, kalın, italik, metin hizası, çoklu seçimde hizalama ve eşit boyut); solda Toolbox;
  ortada cetvelli yüzey (daraltılabilir, açıklamalı bant şeritleri, noktalı ızgara, bağlı alanlar `[alan]`); sağda Field
  List (alanlar, hesaplanmış alanlar, parametreler; sürükle-bırak, sağ tıkla ekle) / Report Explorer ve kategorili
  Property Grid (nesne seçiciyle); altta Group and Sort (grup, sıralama, başlık/altlık) ve Errors (çift tık öğeyi seçer);
  durum çubuğunda konum ve ölçü. Shift/Cmd ile ve çerçeveyle çoklu seçim, 1 mm ızgara (Alt: 0,1 mm), ok tuşları,
  Cmd/Ctrl+D, Cmd/Ctrl+A. Her değişiklik tek geri alınabilir adım; değişiklikten sonra canfxgen ile denetlenir. Önizleme
  sahte veriyle: HTML IDE içinde (JCEF), PDF tarayıcıda. Expression Editor (alanlar, fonksiyonlar, toplamalar, sayfa,
  operatörler, parametreler; metne çift tık ve Property Grid'de "…" ile açılır). Seçili öğenin köşesindeki smart tag:
  metin düzenleme, Summary (Sum/Count/Avg/Min/Max), Format, Can Grow / Word Wrap, Visible When; tabloda satır/sütun ekleme;
  alt raporda rapor seçimi. Field List'te birden çok alan bırakılınca tablo oluşur (başlık bandında sütun başlıkları).
  Kes / kopyala / yapıştır (Cmd/Ctrl+X/C/V, başka banda ya da rapora), araç çubuğunda geri al / yinele, yüzeyde sağ tıkla
  Insert Band ve Delete Band.
  Styles diyaloğu (adlı biçimler; yeniden adlandırma öğelere yansır, yüzey biçimi uygular) ve metin öğesinin smart
  tag'inde Formatting Rules (koşul + biçim, sıralı; kuralı olan öğede "ƒ" işareti).
  Report Explorer'da Styles düğümü (çift tık: Styles), Translations diyaloğu (metin × dil tablosu), başlık bandına tek alan
  bırakılınca başlık metni, Property Grid'de kategorili / alfabetik görünüm, Chart öğesi (tür, kategori, seriler; smart tag),
  rapor / biçim / öğe yazı tipi ailesi, Preview Excel.
- canfxgen: `report preview --format xlsx|csv` ve `--fonts <klasör>` (varsayılan: rapor klasöründen yukarı ilk `Fonts`;
  yazı tipleri PDF'e gömülür, bulunamazsa uyarı).
- Şablon (Reporting): Persistence'ta `Reports/` (gömülü `.cfxreport`, `AddDocuments`) ve `Fonts/` (`AddFonts`), belge
  önbelleği (`AddDocumentCache`); WebAPI'de rapor işleri (`AddReportJobs`: kuyruklu dışa aktarma, abonelikler).
- Rider rapor tasarımcısı: CanFx 0.6.0'ın yeni belge özellikleri: özellik ifadeleri (Properties → Expressions: Color, Background, Bold ... satıra göre), bantta tek/çift satır biçimi ve ifadeli arka plan, detayda çok sütun (sayı, genişlik, boşluk, yön), grupta toplamına göre sıralama, ilk N grup ve parametreli yön, metinde NullValueText, açı, üç nokta, art arda aynı değerler; grafikte etiket deseni. Yeni **Picture Box** öğesi (dosyadan yükle, ifadeyle kaynak, yerleşim; yüzeyde görüntü çizilir). Parametre eklerken tarih / sayı aralığı. İfade editöründe yürüyen toplamlar, PercentOfTotal ve biçim yazımları.
- Rider rapor tasarımcısı: Group and Sort panelinde grupları toplamlarına göre sıralama (`Sum([amount]) desc`) ve ilk N grup sütunları.
- Rider rapor tasarımcısı: Field List'te arama (alan, hesaplanmış alan ve parametre adında / başlığında); aralık parametrelerinde `?ad_Start` / `?ad_End` gösterilir.
- Rider rapor tasarımcısı: **Format String Editor**: Format özelliklerinde "…" düğmesi; kategori (Number, Currency, Percent, Date, Time, Custom), hazır biçimler ve Türkçe örnek değer.
- Rider rapor tasarımcısı: **Design Analyzer** (Errors sekmesinin yerine): validate hatalarının yanında yerleşim uyarıları: çakışan öğeler, sayfa / sütun genişliğini ya da bandı aşan öğeler, boş metin, görüntüsüz Picture Box, kategorisiz grafik, raporu seçilmemiş alt rapor, başlık ve altlığı olmayan grup. Çift tıklayınca öğe seçilir.
- Rider rapor tasarımcısı: **detay raporu** (master-detail): Add Detail Report… (alt kaynak, ana anahtar, alt anahtar), detay raporunun bantları ana detayın altında yüzeyde düzenlenir (başlık, gruplar, detay, altlık, veri yok); Properties → Detail Report (ad, kaynak, anahtarlar, filtre, boşken bas); Insert Band ve Delete Detail Report; validate hataları çift tıklayınca detay raporundaki öğeyi seçer.
- Rapor tasarımcısı: araç kutusunda arama ve gruplar; yeni öğeler (onay kutusu, sayfa bilgisi, sayfa sonu, barkod, panel, sparkline, gösterge) yüzeyde çizilir ve özellikleri düzenlenir; grafikte yeni türler, seri alanı, sıralama, eksen ve gösterge ayarları; her açıda metin; Word önizleme (--format docx).
- Rapor tasarımcısı: akıllı hizalama çizgileri (taşırken diğer öğelerin ve bandın kenar / ortalarına oturur; Alt ile kapalı), düzen komutları (aynı boyut, dikey ortalama, eşit / sıfır aralık, ızgaraya hizalama; biçim çubuğunda ve sağ tık Layout menüsünde).
- Rapor tasarımcısı Property Grid: arama kutusu, açıklama kutusu, varsayılandan farklı değerler kalın, çoklu seçimde ortak özellikler (değer hepsine yazılır).
- Rapor tasarımcısı: Parameters… diyaloğu (tip, varsayılan değer / ifade / tarih aralığı, çok değer, sabit değerler, kaynaktan değerler ve kademeli filtre) ve görsel Filter Editor (alan, işlem, değer satırları; hepsi / herhangi biri; düzenlenebilir ifade önizlemesi).
- Rapor tasarımcısı: Navigation özellikleri ve smart tag menüsü (yer imi, köprü, çapa, ayrıntı raporu, etkileşimli sıralama), filigran / sayfa rengi / stil sayfası / dışa aktarma seçenekleri (rapor özellikleri), açılır bant (DrillDownControl), FillEmptySpace, detay raporunda DataMember; kurallar her öğede ve Visible sütunu; yeni öğelerin smart tag'leri; Collapse Other Bands / Expand All Bands.
- Rapor tasarımcısı: Report Wizard (kaynak, sütun alanları, gruplar, grup / rapor özetleri, yatay sayfa, sayfa numarası, tek-çift satır gölgesi; başlıklarda etkileşimli sıralama, gruplarda yer imi).
- Rapor tasarımcısı: Edit and Reorder Bands diyaloğu (sabit bantları aç / kapat, grupları ve detay raporlarını sırala / sil); Report Explorer'da veri kaynağı ve süzgeç, parametreler, hesaplanan alanlar, biçimlendirme kuralları, çapraz bant öğeleri ve panelin içindeki öğeler (çift tık ilgili diyaloğu açar); durum çubuğunda imlecin bant içindeki yeri (mm).
- Rapor tasarımcısı: yeni öğeler araç kutusunda ve yüzeyde (Shape: elips, yıldız, ok…; Character Comb; Table of Contents), çapraz bant öğeleri diyaloğu ve yüzeyde çizimi, panelin içindeki öğenin seçilmesi (çift tık ya da Report Explorer; özellikler onun); yeni özellikler: dikey çapa, çizgi / kenarlık stili, altı / üstü çizili, sıralamasız grup, grafikte logaritmik eksen, şeritli arka plan, sabit çizgiler, etiket konumu, gösterge başlığı, StepLine, sağdan sola, PDF/A, Excel sayfa başına çalışma sayfası / köprüler / ızgara çizgileri.
- Rapor tasarımcısı: Designer Options (ızgara görünürlüğü ve aralığı, yapışma ve adımı; IDE genelinde saklanır, Align to Grid de bu adımı kullanır) ve grafik serisi düzenleyicisi (Series…: değer ifadesi, gösterge adı, renk, sıra).
- Rapor tasarımcısı: Scatter ve Bubble grafik türleri, ters değer ekseni / ters kategori özellikleri, seri düzenleyicisinde kabarcık büyüklüğü, grupta "Keep footer with last detail".
- Rapor tasarımcısı: yerinde metin düzenleme (çift tık; Enter / Esc, Ctrl+E ifade düzenleyicisi), biçim çubuğunda yazı ailesi, altı / üstü çizili, ön ve arka plan rengi; renk özelliklerinde renk seçici; Expression Editor'da arama, renklendirme ve parantez / tırnak denetimi; Rich Text öğesi; alt bant ekleme / silme; Rule Sheet diyaloğu; yeni özellikler: Can publish, Style first, erişilebilir açıklama, kural adları, Excel hücre biçimi, bant biçimi ve kenarlığı, raporun yazı biçimi, tarih ekseni, pasta açısı ve yönü, not etiketleri, seri süzgeci ve ikincil eksen, sayı türü, etiketli PDF.
- Rapor tasarımcısı: galeri (seçili öğeleri / bandı kaydet, galeriden ekle, raporu şablon olarak kaydet, şablondan yeni; ~/.canfx/report-gallery.json), grafik sihirbazı (tür, kategori, tarih gruplama, değer, seri alanı), veri kaynağı sihirbazı (Excel / JSON / HTTP / adlı SQL bağlantısı için kayıt kodu panoya, raporun kaynağı).
- canfxgen: `report fonts` (Google Fonts kataloğu: `--search`, `--install <aile>`, `--font-cache`); `report preview --download-fonts` raporun eksik ailelerini indirir; önizleme biçimlerine `xls`, `rtf`, `mht`, `txt` eklendi; `validate` ve `preview` temel raporu (`baseReport`) birleştirip çalışır.
- Rider tasarımcı (CanFx 0.6.0): Google Fonts yazı tipi seçici (yazı tipi alanlarında "…"; seçilen aile arka planda iner); üst / alt kenar boşluğu bantları ve dikey bantlar (sütun genişlikleriyle); rulo kağıt; ölçü birimi (cetvel mm / inç / px); PDF içeriği öğesi (Toolbox, Load PDF…, sayfa aralığı); düzenlenebilir alanlar (metin ve onay kutusu: Editable in preview, alan / grup kimliği, salt okunur); temel rapor (Base report); grafikte panel, işaret, çizgi stili / kalınlığı (seri düzenleyicisi), panel aralığı, eksen kırılması (elle ve otomatik); pivot başlık / toplam arka planı; dışa aktarma seçenekleri (PDF form izni, HTML yazı tipi gömme, CSV BOM, görüntü çözünürlüğü / kalitesi / tek dosya / saydamlık); Excel 97-2003, RTF ve metin önizlemesi.
- Şablon: raporlamada `AddGoogleFonts()` (önbellek klasörü `Reporting:FontCache`).
- Derleme: her uyarı hata (testler ve Kotlin eklentisi dahil: `allWarningsAsErrors`).
- Rider tasarımcı: tablo hücresi düzenleyicisi (Edit Cells…: satırlar ve hücreler, sütun / satır birleştirme — Col span, Row span — hiza, kalın, renk, arka plan, biçim; tuvalde satır birleştirme çizilir); yapılandırılmış filtreler (`filters`: `alan İşleç değer, …` ya da `?parametre`); dikey bantlarda sütun sınırı (kesik çizgi, dışı gölgeli).

### Düzeltildi

- canfxgen: `--seed`, `--kinds` ve `--start-id` değer olarak okunmuyordu (Rider'ın Fake Data diyaloğundaki tohum ve
  türler yok sayılıyordu).

### Kaldırıldı

- **Kırıcı**: `canfxgen generate seeder` ve Rider'daki **Seed Data...** (JSON seed dosyaları, `{Entity}Seeder`,
  `{Entity}SampleSeeder`, `{Entity}SeedData`). Sahte veri için `generate fake-data`. Var olan projelerde üretilmiş
  seeder'lar CanFx 0.6.0'da derlenmez (`CanFx.Persistence.Seeding` kaldırıldı); onları sil ya da veriyi `HasData`'ya taşı.

### Değişti

- Şablon: kimlik başlangıç verisi (yetkiler, sistem rolleri, başlangıç yetkileri, yönetici) CanFx.Security.EntityFrameworkCore
  ile: `Persistence/Seeding/IdentitySeed.cs` (`AddCanIdentitySeed`) ve DbContext ayarında `UseCanIdentitySeeding`.
  EF Core'un seed kancasıyla açılıştaki migration, `dotnet ef database update` ve migration bundle'ı aynı kodu çalıştırır
  (önceden yalnızca uygulama açılışında). Çok kiracılıda yalnızca host'ta çalışır. `IdentitySeeder.cs` kaldırıldı.
- Şablon: CanFx paketleri 0.6.0.

- Şablon / canfxgen: yeni proje ekranındaki seçenek adları ve açıklamaları, şablonun kendi açıklaması İngilizce
  (Infrastructure, Module, Security, Tenancy, Development; Identity key type). OpenTelemetry artık Infrastructure
  grubunda.
- Şablon / canfxgen / Rider: event bus broker seçimi kaldırıldı. Event bus + outbox seçildiğinde outbox, inbox ve süreç
  içi taşıyıcı kurulur; Kafka, RabbitMQ ya da Azure Service Bus'ı geliştirici elle ekler. Adımlar oluşturulan kodda
  TODO olarak: `Infrastructure/Messaging/EventBusServiceRegistration.cs` (kayıt kodu), `Directory.Packages.props` ve
  Infrastructure .csproj (paket), `appsettings.json` (ayar örnekleri), `appsettings.Development.json` ve
  `docker-compose.yml` (yerel servis). `canfxgen add feature kafka | rabbitmq | azure-service-bus` ve Rider'daki
  karşılıkları kaldırıldı; bu adlar artık TODO'yu gösteren bir hata verir. Yeni proje ekranında yalnızca özellikler ve
  kimlik anahtar tipi kalır.

### Düzeltildi

- Şablon: gizli değerlerin (JWT anahtarı, Seed:AdminPassword, Postman, SMTP, S3 ...) user-secrets'a ya da
  appsettings.json'a yazılabileceği açıklandı; ikisi de okunur, sıra appsettings.json < appsettings.{Ortam}.json <
  user-secrets < ortam değişkeni. Önceki açıklamalar ve seed uyarısı yalnızca user-secrets diyordu.
- Şablon: nuget.org'a ulaşılamadığında (ağ yok) NU1900 "güvenlik açığı verisi alınamadı" uyarısı derlemeyi durdurmaz;
  bulunan açıklar (NU1901 ile NU1904) yine hata verir.
- Şablon: proje adının bir bölümü rakamla başlıyorsa (CanFx.Generator.Scenario.1) ad alanı ve using'ler geçersiz
  oluyordu; o bölümün başına alt çizgi eklenir (CanFx.Generator.Scenario._1). Klasör ve proje adları da aynı.

## [0.7.0] - 2026-11-17

### Eklendi

- canfxgen: `migration add <Ad> | remove | list | update`: `dotnet ef`'i Persistence (migration'lar) ve WebAPI (ayarlar)
  projeleriyle çalıştırır; önce `dotnet tool restore`. `add --startup-mode Migrate`: Development açılışını Migrate yapar.
- canfxgen: `database [postgres|sqlserver]`: veritabanını seçer; sağlayıcı satırı, docker-compose servisi ve volume'u,
  uygulama konteynerinin bağlantısı, Development bağlantı dizesi ve DevServices satırı yorumdan açılır, diğer sağlayıcı
  yorumlanır (`--preview`). Paket eklenmez; eksikse `dotnet add package` komutu verilir. Elle ayarlanmış başka bir
  sağlayıcıya (SQLite, MySQL ...) dokunulmaz. Rider: CanFx → **Database...**
- canfxgen / Rider Features: modüller (değişiklik geçmişi, ayarlar, raporlama) de sonradan eklenip çıkarılır. Tablo
  ekleyen / kaldıran özelliklerde (event bus + outbox ve bu modüller) yeni migration eklenmesi hatırlatılır.
- Rider: CanFx → **Migrations** → Add Migration / Update Database / Remove Last Migration.
- Şablon: `.config/dotnet-tools.json` ile `dotnet-ef` EF Core sürümüne sabitlendi (`dotnet tool restore`); migration
  komutu (Persistence + WebAPI) README'de ve `appsettings.Development.json`'da tam haliyle.

### Değişti

- CanFx paketleri 0.5.1 (SignalR Redis ve Cbor güvenlik düzeltmeleri dahil). Şablon: giriş `LoginGuard` üzerinden hesap + IP başına hatalı deneme sınırı uygular (saldırgan
  yalnızca kendi IP'sini engeller); hesap genelindeki kilit daha yüksek sınırla (20) ikinci hattır. Settings modülü
  varsa sınırlar yönetim ekranından değişir (`CanSettingKeys.Login`). Redis varsa sayaçlar Redis'te
  (`UseForLoginThrottle`).
- Şablon / canfxgen / Rider: event bus taşıyıcısı seçilebilir: RabbitMQ (varsayılan), Kafka (Development'ta docker'dan
  başlatılır) ya da Azure Service Bus (`EventBusTransport`). Sonradan `canfxgen add feature kafka | azure-service-bus |
  rabbitmq` ile değişir; taşıyıcı eklemek event bus'ı da açar, çıkarmak RabbitMQ'ya döner.
- Şablon / canfxgen / Rider: `Resilience` (dayanıklılık): tüm HttpClient'lara zaman aşımı, üstel yeniden deneme ve devre
  kesici (`CanFx.Resilience.Http`), kod için adlı pipeline (`default`); ayarlar appsettings → `Resilience`. Sonradan
  `canfxgen add feature resilience`.
- canfxgen / Rider Features: yeni proje ekranındaki TÜM özellikler sonradan eklenip çıkarılır: OTP, e-posta 2FA, passkey,
  dış hesapla giriş (tabloları her projede var; migration gerekmez) ve çoklu kiracılık (sütun ekler; mevcut verinin
  tenant'lara atanması kullanıcıdadır). Veriyle ilgili sonuçlar önizlemede uyarı olarak gösterilir. Yalnızca kimlik
  anahtar tipi (IdKeyType) proje açılırken seçilir.
- CanFx paketleri 0.4.1: DevServices profilli servisleri (Redis, RabbitMQ, Elasticsearch ...) de başlatır.
- canfxgen mekanizmalar: transaction ve log yalnızca komutlara eklenir (sorgu veri değiştirmez); durum da yalnızca
  komutları sayar. Transaction kapatılınca handler kendisi kaydeder: `IUnitOfWork` enjekte edilir ve her `return`'den önce
  `SaveChangesAsync` eklenir (yerleştirilemezse handler'a TODO yazılır); geri açılınca eklenen satır kalkar.
- canfxgen: önizlemede çıkan, elle yapılması gereken uyarılar koda da `TODO(canfxgen)` olarak yazılır: eksik veritabanı
  paketi (`dotnet add` komutu, sağlayıcı satırının üstünde), veritabanı değişince eski migration'lar, tablo ekleyen /
  kaldıran özellikte yeni migration (BaseDbContext), yerleştirilemeyen yama parçaları ve kapanan özellikte silinmeyen
  değiştirilmiş dosyalar (dosyanın başında).
- Şablon: veritabanı sağlayıcısının paketleri (Npgsql, SqlServer, Pkcs) ve Hangfire depo paketleri sabit sürümle
  yorumda verilmez; kullanıcı güncel sürümü `dotnet add package` ile ekler (komutlar açıklamalarda ve README'de).

### Düzeltildi

- Veritabanı paketi komutları (canfxgen database uyarıları ve TODO'ları, README, şablon açıklamaları) Microsoft paketleri için
  EF Core sürümünü verir (`--version`, `.config/dotnet-tools.json` → dotnet-ef): sürümsüz komut EF Core 11'i getiriyor ve
  .NET 10 projesine kurulamıyordu (NU1202).
- Şablon: seçilmeyen kimlik özelliklerinin (OTP, e-posta 2FA, passkey, dış hesapla giriş) kodu artık üretilmez:
  komutlar, servisler (TwoFactorCookie, TwoFactorCodeVerifier, RecoveryCodeIssuer ...), iş kuralları, hata kodları,
  DTO'lar ve controller'lardaki istek tipleri. Hesap güvenliği yanıtı (`/api/auth/account/security`) yalnızca açık
  özelliklerin alanlarını içerir. Doğrulamaya iki bileşim eklendi (yalnızca e-posta 2FA; yalnızca OTP + dış giriş).
- canfxgen: `new` (etkileşimli) özellik listesinde Postman eşitleme yoktu (Rider'ın yeni proje ekranında vardı).

## [0.6.0] - 2026-11-04

### Eklendi

- canfxgen: `mechanisms <Hedef>`: hedefteki mekanizmaların durumu (açık / kapalı / karışık; `--json`).
- canfxgen: `generate seeder --describe` (mevcut seed durumu), `--data <kayıtlar.json>` (başlangıç kayıtları dosyaya
  ya da HasData'ya yazılır), `--sample-kinds "Name=City"` (örnek değer türü), `--preview`.

### Değişti

- Rider: Mechanisms, Features ve Seed Data diyalogları projenin mevcut durumuyla açılır (Keep yerine On / Off /
  Mixed); yalnızca değiştirilen satırlar uygulanır. Generate CRUD son seçilen mekanizmaları hatırlar.
- Rider: Seed Data: başlangıç kayıtları diyalogdaki tabloda girilir (JSON ya da migration), var olanlar tabloda
  gelir; örnek veride kayıt sayısı ve alan başına değer türü (örnekli) seçilir. TODO'lu boş dosya kalmaz.
- canfxgen: `--has-data` artık zorunlu veriyi JSON + seeder yerine migration'a yazar (ikisi birden değil). Enum
  alanları JSON'da adıyla yazılır (`"tone": "Warm"`).
- Şablon: geliştirme servisleri (veritabanı, Redis, Elasticsearch, RabbitMQ, mailpit) varsayılan portlarıyla başlar;
  port doluysa (bilgisayardaki PostgreSQL, başka bir proje) sıradaki boş port kullanılır ve uygulama o porta bağlanır.
  `Program.cs`: `AddCanDevServices(config, builder.Environment)`. CanFx 0.4.0.

## [0.5.0] - 2026-11-03

### Değişti

- Şablon: `Development/DevServicesSetup.cs` kaldırıldı. Geliştirme servisleri yalnızca `appsettings.Development.json`'dan
  okunur: servis başına docker-compose adı (`Compose`) ve adresin okunduğu ayar (`AddressFrom`); `Program.cs`'te tek
  satır (`AddCanDevServices(config)`). Veritabanı satırı PostgreSQL / SQL Server için yorumda hazır.
- CanFx paketleri 0.3.0.

## [0.4.0] - 2026-11-03

### Düzeltildi

- Şablon: `--Passkey false` ile oluşturulan proje açılmıyordu (passkey komutları `IPasskeyService` istiyordu ama servis
  kayıtlı değildi). Passkey kapalıyken passkey komutları projeye girmez. Doğrulama artık uygulamayı açıp
  `/health/live`'ın 200 döndüğünü de denetler.

### Eklendi

- Rider eklentisi: sağ tık → **CanFx** alt menüsü (Generate CRUD, Add Seed Data, Mechanisms, Rate Limit, Features) ve
  Domain projesinde **Add → CanFx Entity** (yalnızca ad sorulur). Var olan dosyaları değiştiren eylemler önce satır
  farkı olarak gösterilir, onayla uygulanır.

- canfxgen: `generate entity <Ad> [--folder <klasör>] [--id Guid|int|long]`: Domain'de yeni entity; taban sınıf
  seçenekleri (Entity, AuditedEntity, FullAuditedEntity, AggregateRoot ...) ve her birinin eklediği alanlar dosyada
  yorum olarak durur, seçim sınıf satırında yapılır.
- canfxgen: `add` / `remove feature <ad>`: redis, search, event-bus, hangfire, file-storage, realtime, sms,
  open-telemetry ve postman sonradan eklenir / çıkarılır. Kurallar elle yazılmaz: şablon projenin seçenekleriyle özellik
  kapalı ve açık olarak üretilir, fark (paket, kayıt, appsettings, docker-compose, yeni dosyalar) projeye bağlamıyla
  yama olarak uygulanır; yerleştirilemeyen parça elle yapılmak üzere raporlanır. `--preview` ile önce görülebilir.
  Şema ya da kimlik akışını değiştiren seçenekler (çoklu kiracılık, OTP, passkey, ayarlar, raporlama ...) desteklenmez.
- Şablon: `canfx.json` projenin şablon seçeneklerini tutar (canfxgen okur; eski projelerde dosyalardan çıkarılır).
- canfxgen: `rate-limit <politika> <uç>`: uca (istek, `Controller.Action`, controller ya da özellik)
  `[EnableRateLimiting("ad")]` bağlar; politika appsettings'te yoksa `RateLimiting:Policies` altına eklenir
  (`--permit`, `--window`, `--partition-by`). Hazır politikalar `auth` ve `sensitive`; `--remove` bağı kaldırır.
- canfxgen: `enable` / `disable <mekanizma...> <hedef>`: önbellek, log, transaction, yetki ve dinamik sorgu sonradan
  açılıp kapatılır. Hedef bir istek (`CreateBrandCommand`), özellik (`Brands`) ya da entity (`Brand`, özelliğin tüm
  istekleri). İstek sınıfına arayüz ve üyeleri (Permissions, CacheKey/CacheTags ...) eklenir ya da çıkarılır; dosyanın
  geri kalanına dokunulmaz. `--preview` değişiklikleri satır farkı olarak gösterir, dosyalara yazmaz (`--json` ile IDE için).
- canfxgen: `generate seeder <Entity>`: `{Entity}Seeder` (her ortamda; `Seeding/Data/{çoğul}.json`'dan, doğal anahtarla
  eşleşmeyen eksik kayıtlar eklenir), `{Entity}SampleSeeder` (yalnızca geliştirmede, `SampleData` ile alan adına ve
  tipine göre örnek değer; ilişkili kayıtlar var olanlardan seçilir), ilişkilere göre sıra önerisi; `--has-data` ile
  EF Core `HasData` (migration'a yazılır), `--required-only`, `--sample-only`, `--count`.
- canfxgen: yanıtlarda eklenmeyen denetim alanları yorum olarak (`// public string? CreatedBy ...`) ve soft delete
  açıklaması; `Created...Response`'ta `UpdatedAt` yok.
- Şablon: veritabanını şablon seçmez; PostgreSQL ve SQL Server için her şey yorum satırı olarak hazır gelir
  (`Directory.Packages.props` ve Persistence `.csproj`'ta paket, `PersistenceServiceRegistration.cs` → "Veritabanı"
  bölümünde sağlayıcı satırı, `docker-compose.yml`'de servis ve volume, `appsettings.Development.json`'da yerel bağlantı
  dizesi). Sağlayıcı seçilmeden açılan uygulama ne yapılacağını söyleyen bir hatayla durur.
- Şablon: `appsettings.Development.json` seçilen özelliklere göre hazır gelir: `DevServices` (servis başına mod),
  `Postman` ve seçilen Redis / Elasticsearch / RabbitMQ için docker-compose adresleri (açılışta docker'da başlatılır).
  `canfxgen add/remove feature` bu dosyayı da günceller. `DevServices` ve `Postman` artık `appsettings.json`'da yok.
- Şablon: `Database:StartupMode` (`Migrate` / `Recreate` / `None`); Development'ta `Recreate` ve örnek veri seed'i.
- Şablon: geliştirme servisleri (CanFx.DevServices): veritabanı vb. bilgisayarda çalışmıyorsa docker-compose'dan başlatılır.
- Şablon: uygulama `Dockerfile`'ı ve `docker compose --profile app` servisi.
- Şablon: Postman eşitleme (`--Postman`, varsayılan açık; anahtar user-secrets'ta).
- canfxgen: `add/remove feature`'da Rider'ın biçimlendirdiği satırlar (boşluk farkı) zaten var sayılır; aynı
  `PackageReference` iki kez eklenmez (NU1008).

### Değişti

- Şablon: `AppUser` yalnızca alan taşır (taban sınıf seçenekleri yorumda); kayıt, profil ve rol işlemleri
  `Application/Services/Users/AppUserService.cs`'te.
- Dosya başına tek tip: şablondaki ve canfxgen'in ürettiği handler'lar `{İstek}Handler.cs`'te; diğer çok tipli
  dosyalar da bölündü. Doğrulama bu kuralı denetler.
- Metinler kodda değil, özellik başına gömülü çeviri dosyalarında (`Features/{Özellik}/Localization/{özellik}.{dil}.json`);
  hata kodları `özellik.anahtar` (ör. `auth.invalid_credentials`, `roles.role_not_exists`). **Kırıcı:** istemciler eski
  kodları (`invalid_credentials`, `role.not_exists` ...) kullanıyorsa güncellenmeli. Alan adları da çevrilir
  (`Application/Localization/fields.{dil}.json`). canfxgen yeni entity'nin kodlarını ve çeviri dosyalarını üretir;
  doğrulama her kodun her dilde metni olduğunu denetler.
- appsettings: her bölüm eksiksiz ve açıklamalı (tüm ayarlar, varsayılanları, geçerli değerleri, gizli olanlar);
  seçilmeyen özelliğin bölümü dosyaya girmez; `appsettings.Development.json` yalnızca farklı değerleri tutar.
- Geçersiz ayar açılışta durdurur: bölümlerde yanlış yazılmış anahtar (ör. `"PermitLimt"`), bilinmeyen
  `Mail:Provider` / `Storage:Provider`, hatalı değer tipi.
- CanFx paketleri 0.2.1.

## [0.3.3] - 2026-11-02

### Düzeltildi

- Tire içeren proje adında (`CanFx.Shop-Api`) çözüm derlenmiyordu: klasörler adı olduğu gibi, proje referansları ve
  namespace'ler tiresi `_` yapılmış haliyle kullanıyordu. Artık ad her yerde tek biçimde: kodda, proje ve klasör
  adlarında `CanFx.Shop_Api`; Docker, veritabanı, bucket ve e-posta adlarında `canfx-shop-api`. Doğrulamaya tireli
  adla bir çözüm eklendi.

## [0.3.2] - 2026-10-30

### Değişti

- "CanFx sürümü" ve "CanFx paket kaynağı" artık şablonun seçeneği değil: Rider, Visual Studio'ya özel `ide.host.json`'u
  okumadığı için 0.3.1'deki gizleme Rider'da işe yaramıyordu. CanFx sürümü şablon paketlenirken yazılır; paketler her
  zaman nuget.org'dan gelir. `canfxgen new --feed` kaldırıldı. Yayınlanmamış Core paketleriyle deneme yalnızca
  `templates/verify-templates.sh` ile (`CANFX_VERSION`, `CANFX_FEED`).

## [0.3.1] - 2026-10-30

### Değişti

- Şablonun Rider / Visual Studio "New Solution" ekranında ikonu var; "CanFx paket kaynağı" ve "CanFx sürümü" alanları
  gizlendi (paketler nuget.org'dan, sürüm şablonla birlikte gelir). Komut satırında `--CanFxFeed` / `--CanFxVersion`
  yerel paketlerle denemek için duruyor.

## [0.3.0] - 2026-10-28

### Değişti (kırıcı)

- Aracın NuGet paketi `CanFxGen` → **`CanFx.Generator`** (CanFx paket ailesinin parçası olarak görünsün):
  `dotnet tool install -g CanFx.Generator`. Komut aynı: `canfxgen`. Kod üreten motor `CanFx.Generator.Engine`
  (ayrı paket olarak yayınlanmaz). Rider eklentisinin adı "CanFx Generator".

## [0.2.0] - 2026-10-21

### Değişti (kırıcı)

- Araç yeniden adlandırıldı: paket `CanFx.Generator.Cli` → **`CanFxGen`**, komut `can-gen` → **`canfxgen`**
  (`dotnet tool install -g CanFxGen`). Koddaki işaretler `TODO(canfxgen)` ve `// canfxgen:...` oldu; 0.1.0 şablonuyla
  oluşturulmuş çözümlerdeki eski `// can-gen:...` işaretleri de tanınır.
- `--project`, `--force` ve `--dry-run` seçenekleri kaldırıldı: komutlar bulunulan çözüm klasöründe çalışır, var olan
  dosyaların üzerine yazılmaz (Rider eklentisinden de kaldırıldı).

### Değişti

- Geliştirici araçları CanFx (Core) reposundan bu repoya taşındı (geçmişiyle). Şablon CanFx paketlerini nuget.org'dan
  kullanır; sürümü `Directory.Build.props` → `CanFxVersion` (şablon kendi sürümüyle yayınlanır).

### Eklendi

- Rider eklentisi JetBrains Marketplace'te: İngilizce arayüz, ikon, açıklama; sürümü Generator ile aynı, `v*`
  etiketinde CI ile yayınlanır (isteğe bağlı imza).

## [0.1.0] - 2026-10-21

İlk sürüm, CanFx 0.1.0 ile birlikte Core reposundan yayınlandı: `canfx-monolith` şablonu, can-gen (CRUD, komut,
sorgu, dinamik sorgu üretimi), Rider eklentisi.
