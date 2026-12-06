# CanAppTemplate

CanFx paketleriyle nArchitecture düzeninde kurulmuş monolith (Clean Architecture + CQRS) uygulama.

```
src/
  CanAppTemplate.Domain           Entities/, Constants/
  CanAppTemplate.Application      Features/{Çoğul}/Commands|Queries|Constants|Profiles|Rules
                                  Services/Repositories (I{Entity}Repository), Services/AuthService ...
                                  ApplicationServiceRegistration.cs
  CanAppTemplate.Persistence      Contexts/BaseDbContext, EntityConfigurations/ (FakeData/), Repositories/, Seeding/
                                  PersistenceServiceRegistration.cs
  CanAppTemplate.Infrastructure   dış bağlantılar, her biri kendi klasöründe:
                                  Mailing/, Sms/, FileStorage/, Search/, Messaging/ (event bus), BackgroundJobs/ (Hangfire),
                                  Caching/ (Redis), Realtime/ (SignalR) → {Ad}ServiceRegistration.cs
                                  InfrastructureServiceRegistration.cs (yalnızca hepsini çağırır)
  CanAppTemplate.WebAPI           Controllers/, kimlik akışı (JWT HttpOnly cookie'de), Program.cs
```

Hatalar exception olarak fırlar (`BusinessException` → 400, `NotFoundException` → 404, `ValidationException` → 400 ...)
ve ProblemDetails yanıtına çevrilir.

## İlk çalıştırma

1. CanFx paketleri nuget.org'dan gelir; ek ayar gerekmez (yerel / özel kaynak için `nuget.config`'teki nota bak).
2. Veritabanını seç:
   1. Sağlayıcının paketini ekle. Sürüm EF Core'un ana sürümüyle (`.config/dotnet-tools.json` → `dotnet-ef`, şu an 10)
      aynı olmalı: sürüm vermezsen en yenisi gelir ve EF Core 11 paketleri .NET 10 projesine kurulamaz (NU1202). Çözüm
      klasöründe:

      ```bash
      dotnet add src/CanAppTemplate.Persistence package Npgsql.EntityFrameworkCore.PostgreSQL                    # PostgreSQL (10.x)
      dotnet add src/CanAppTemplate.Persistence package Microsoft.EntityFrameworkCore.SqlServer --version 10.0.13 # SQL Server
      dotnet add src/CanAppTemplate.Persistence package System.Security.Cryptography.Pkcs --version 10.0.13       # SQL Server ile (*)
      ```

      Npgsql'in kendi sürüm numarası var; sürüm vermeden en yeni 10.x gelir (Npgsql 11 çıkınca `--version 10.0.x` ver).

      (*) SQL Server paketi güvenlik açığı olan eski bir `System.Security.Cryptography.Pkcs` getiriyor; güncelini
      eklemezsen derleme NU1903 ile durur.

      Sürüm `Directory.Packages.props`'a, paket Persistence projesine yazılır. EF Core'u yükseltirken (dotnet-ef ile
      birlikte) bu paketleri de aynı sürüme al.
      Başka bir veritabanı seçersen paketini ve `options.UseXxx(...)` satırını sen eklersin, ör.:

      | Veritabanı | NuGet paketi | Sağlayıcı satırı |
      | --- | --- | --- |
      | PostgreSQL | `Npgsql.EntityFrameworkCore.PostgreSQL` | `options.UseNpgsql(...)` |
      | SQL Server | `Microsoft.EntityFrameworkCore.SqlServer` (+ `System.Security.Cryptography.Pkcs`) | `options.UseSqlServer(...)` |
      | SQLite | `Microsoft.EntityFrameworkCore.Sqlite` | `options.UseSqlite(...)` |
      | MySQL / MariaDB | `Pomelo.EntityFrameworkCore.MySql` | `options.UseMySql(..., ServerVersion.AutoDetect(...))` |
      | Oracle | `Oracle.EntityFrameworkCore` | `options.UseOracle(...)` |
   2. Gerisi PostgreSQL / SQL Server için tek adım: Rider'da sağ tık → **CanFx → Database...** ya da
      `canfxgen database postgres` (veya `sqlserver`); önce önizleme gösterilir. Elle yapmak ya da başka bir veritabanı
      (SQLite, MySQL ...) kullanmak istersen her şey yorum satırı olarak hazır (YAML'da satır başındaki `# `'yi
      boşluğuyla birlikte sil):
      - `src/CanAppTemplate.Persistence/PersistenceServiceRegistration.cs` → "Veritabanı": `UseNpgsql` / `UseSqlServer`
        satırı (ve `throw` satırını sil)
      - `docker-compose.yml`: `postgres` / `sqlserver` servisi ve volume'u
      - `src/CanAppTemplate.WebAPI/appsettings.Development.json`: yerel bağlantı dizesi ve `DevServices` → `"Database"` satırı

   Uygulama Development'ta açılırken veritabanı (ve seçtiğin Redis / Elasticsearch, eklediğin broker) bilgisayarında
   çalışıyorsa onu kullanır, çalışmıyorsa `docker-compose.yml`'den başlatır (Docker Desktop açık olmalı).
   Ayar: `appsettings.Development.json` → `DevServices`: servisin docker-compose'daki adı (`Compose`), adresinin okunduğu
   ayar (`AddressFrom`) ve modu (`Auto` / `Docker` / `Local` / `Off`). Kod gerekmez; yalnızca Development'ta çalışır.
3. Gizli değerler (appsettings'e YAZMA):

   ```bash
   cd src/CanAppTemplate.WebAPI
   dotnet user-secrets set 'Security:Jwt:SigningKey' '<en az 32 karakter>'
   dotnet user-secrets set 'Security:VerificationCodeKey' '<en az 32 karakter, JWT anahtarından farklı>'
   dotnet user-secrets set 'Seed:AdminPassword' '<yönetici şifresi>'
   ```

   zsh'te `!` içeren değerleri tek tırnakla yaz.
4. `dotnet run --project src/CanAppTemplate.WebAPI` → http://localhost:5280/docs

## Entity ekleme (canfxgen)

Entity'yi `CanAppTemplate.Domain/Entities` içinde yaz, ardından Rider'da entity dosyasına sağ tıkla → **CanFx → Generate
CRUD** (ya da terminalde `canfxgen generate crud Brand`; komut/sorgu eklemek için `canfxgen generate command|query`). Üretilen dosyalar:

- `Application/Features/Brands/Commands/{Create,Update,Delete}/` — komut, handler (`...CommandHandler.cs`), validator, `Created/Updated/DeletedBrandResponse`
- `Application/Features/Brands/Queries/{GetById,GetList,GetListByDynamic}/` — sorgu, handler (`...QueryHandler.cs`), `GetByIdBrandResponse`, `GetListBrandListItemDto`
- `Application/Features/Brands/{Constants,Profiles,Rules}/` — `BrandsMessages`, `BrandsOperationClaims`, `MappingProfiles`, `BrandBusinessRules`
- `Application/Services/Repositories/IBrandRepository.cs`, `Persistence/Repositories/BrandRepository.cs`
- `Persistence/EntityConfigurations/BrandConfiguration.cs`
- `WebAPI/Controllers/BrandsController.cs` (`/api/v1/Brands`)

Generator `// canfxgen:...` işaretlerinin olduğu yerlere ekleme yapar; bu satırları silme. Senin doldurman gereken yerler
`TODO(canfxgen)` ile işaretlidir (Rider: View → Tool Windows → TODO).

## Özellik ekleme / çıkarma

```bash
canfxgen add feature redis --preview     # önce neyin değişeceğini gör
canfxgen add feature redis
canfxgen remove feature search
```

Yeni proje ekranındaki tüm özellikler sonradan eklenip çıkarılabilir (Rider: CanFx → Features):

- Altyapı: `redis`, `search`, `event-bus`, `hangfire`, `file-storage`, `realtime`, `sms`, `open-telemetry`, `postman`,
  `resilience` (HttpClient'lara yeniden deneme + devre kesici)
- Event bus broker'ı (Kafka, RabbitMQ, Azure Service Bus) canfxgen ile eklenmez: event bus süreç içi taşıyıcıyla (outbox
  ile) kurulur, broker'ı sen eklersin. Adımlar `Infrastructure/Messaging/EventBusServiceRegistration.cs` içindeki
  TODO'da; paket, appsettings ve docker-compose satırları ilgili dosyalarda TODO olarak hazır.
- Modüller (tablo ekler; migration kullanıyorsan yeni migration): `audit-trail`, `settings`, `reporting`
- Kimlik (tabloları her projede var, migration gerekmez): `otp`, `email-two-factor`, `passkey`, `external-login`, `kvkk` (canlıda açılışta KVKK hatırlatmalarını log'a yazar; yalnızca uyarır), `captcha` (giriş / kayıt / şifre sıfırlama uçlarında bot koruması; kapalı gelir, appsettings → `Captcha`)
- `multi-tenancy`: kod eklenir ama mevcut verinin tenant'lara atanması sende; çıkarılırsa tüm tenant'ların verisi
  herkese görünür olur. Veriyle ilgili sonuçlar önizlemede uyarı olarak gösterilir.

Yalnızca kimlik anahtar tipi (`IdKeyType`) proje açılırken seçilir. Paket, servis kaydı, appsettings bölümü ve
docker-compose servisi birlikte eklenir / çıkarılır.
canfxgen şablonu projenin seçenekleriyle (`canfx.json`) özellik kapalı ve açık olarak üretip farkı projeye uygular;
projede değiştirdiğin yerlerde yerleştiremediği parçayı elle yapman için raporlar.

## Mekanizmaları sonradan açıp kapatma

```bash
canfxgen enable caching Brand --preview          # önce neyin değişeceğini gör
canfxgen enable caching Brand                    # Brands özelliğinin tüm sorguları önbellekte
canfxgen disable secured logging CreateBrandCommand
canfxgen disable dynamic-query Brand             # GetListByDynamic dosyaları, eşlemesi ve uçları kaldırılır
```

Mekanizmalar: `caching`, `logging`, `transaction`, `secured`, `dynamic-query`. Yalnızca istek sınıfının arayüzleri ve
ilgili üyeleri değişir; handler ve kendi eklediklerin olduğu gibi kalır (transaction kapatılırken handler kaydetmiyorsa uyarılır).

## Hız sınırı

Genel sınır (Global), giriş/kayıt (`auth`) ve hassas işlemler (`sensitive`) hazır; uygulamanın kendi sınırları
appsettings'te `RateLimiting:Policies` altında. Bir uca bağlamak:

```bash
canfxgen rate-limit reports GetSalesReportQuery --permit 20 --window 00:01:00 --partition-by Tenant
canfxgen rate-limit sensitive OrdersController.Cancel
canfxgen rate-limit reports GetSalesReportQuery --remove
```

Uca `[EnableRateLimiting("reports")]` eklenir; politika appsettings'te yoksa yazılır. Tanımsız politika kullanan uç
uygulamayı açılışta durdurur.

## Başlangıç verisi (seed)

**Kimlik verisi** (her ortamda): yetkiler (`AppOperationClaims`), sistem rolleri (`Roles`), başlangıç yetkileri
(`AppOperationClaims.RoleGrants`) ve yönetici hesabı (`Seed:AdminEmail`, `Seed:AdminPassword`). Ayarı
`Persistence/Seeding/IdentitySeed.cs`'te. EF Core'un seed kancasıyla çalışır: açılıştaki migration (`Migrate` /
`Recreate`), `dotnet ef database update` ve migration bundle'ı aynı kodu çalıştırır. Tekrar çalışması güvenlidir:
eksikler eklenir, yönetim uçlarından geri alınan yetki geri gelmez, koddan çıkarılan yetki "kullanımdan kalktı" olur.

**Sahte veri** (geliştirme): entity'ye özel, tekrarlanabilir Türkçe veri (`CanFx.FakeData`), EF Core `HasData` ile
migration'a yazılır.

```bash
canfxgen generate fake-data Category --count 10
canfxgen generate fake-data Product --count 50 --kinds "Name=ProductName; Price=Price(50, 5000)"
canfxgen generate fake-data Product --describe     # alanlar, tahmin edilen türler ve örnek kayıtlar (JSON)
```

- `Persistence/EntityConfigurations/FakeData/ProductFakeData.cs`: sabit değerli kayıtlar (aynı seed → aynı veri, migration
  her seferinde değişmez). `ProductConfiguration`'a `builder.HasData(ProductFakeData.Items)` eklenir.
- Tür alan adından tahmin edilir (Email → e-posta, Price → fiyat, Slug → `Slug(Name)` ...); `--kinds` ile değiştirilir.
  Türlerin listesi: `canfxgen generate fake-data --kinds-list`.
- İlişkiler: `CategoryId` gibi alanlar Category'nin sahte kayıtlarından seçilir; önce Category'yi üret.
- Ardından migration ekle: `dotnet ef migrations add AddFakeData ...`.
- **Dikkat**: `HasData` migration'la her ortama gider. Yayından önce `builder.HasData(...FakeData.Items)` satırını ve
  dosyayı sil (`canfxgen generate fake-data Product --remove`), yeni migration ekle.

## Metinler ve diller

Hata mesajları kodda değil, özellik başına çeviri dosyalarında; dosyalar Application DLL'ine gömülür:

```
Application/Features/Brands/Constants/BrandsBusinessMessages.cs   BrandNotExists = "brands.brand_not_exists"  (yalnızca kod)
Application/Features/Brands/Localization/brands.tr.json           { "brands": { "brand_not_exists": "Brand kaydı bulunamadı." } }
Application/Features/Brands/Localization/brands.en.json           { "brands": { "brand_not_exists": "Brand not found." } }
Application/Localization/fields.{dil}.json                        alan adları (doğrulama mesajlarında): { "fields": { "Name": "Ad" } }
```

- Kod (`özellik.anahtar`) istemciyle sözleşmedir: yanıtta `"code"` alanı; metin isteğin diline göre `"detail"`'da.
- Yer tutucu: `"{name} adında bir marka var."` + `throw new BusinessException(...) { Code = ... }.With("name", name)`.
- canfxgen her entity için kodları ve iki dilin dosyalarını üretir. Development'ta bir dilde eksik kalan metinler açılışta loglanır.
- Yeni dil: dosyaların `.{dil}.json` kopyası + `Program.cs`'te `SupportedCultures`.
- Kod değiştirmeden metni ezmek için WebAPI/Localization/`{dil}.json` (ör. müşteriye özel metinler).

## Kimlik anahtar tipi

Kullanıcı, rol, yetki, oturum, passkey gibi kimlik tablolarının Id tipi tek yerde seçilir: kökteki `Directory.Build.props`

```xml
<Using Include="System.Guid" Alias="IdentityKey" />   <!-- System.Int32 | System.Int64 -->
```

Kod her yerde `IdentityKey` kullanır (`Role<IdentityKey>`, `IRepository<AppUser, IdentityKey>` ...); yeni kayıt anahtarı
`IdentityKeys.New()` ile alınır (Guid: kodda v7, int / long: veritabanı üretir). Tipi değiştirince başka dosyaya dokunma,
yalnızca yeni bir migration ekle (var olan veritabanında veri taşıması gerekir). Uygulama entity'lerinin (ör. `Color : Entity<int>`)
anahtarı bundan bağımsızdır, her entity kendi tipini seçer.

## Roller ve yetkiler

- **Yetkiler kodla tanımlanır:** her özellik `Features/{Çoğul}/Constants/{Çoğul}OperationClaims.cs`, toplu liste
  `Application/Services/OperationClaims/AppOperationClaims.cs`. Açılışta veritabanı bu listeye eşitlenir; koddan çıkan
  yetki silinmez, "kullanımdan kalktı" olur ve kimseye etki etmez.
- **Dağıtım çalışırken yapılır** (`/api/identity/...`, yetkiler `IdentityPermissions`):
  - `GET/POST/PUT/DELETE /api/identity/roles` — rol listesi, oluştur, düzenle, sil
  - `POST /api/identity/roles/{id}/permissions/grant|revoke` — role yetki ver / al (`{ "operationClaimIds": [...] }`)
  - `GET /api/identity/operation-claims` — yetki kataloğu
  - `GET /api/identity/users/{userId}/authorization` — kullanıcının rolleri ve yetkileri
  - `POST|DELETE /api/identity/users/{userId}/roles/{roleId}` — rol ata / kaldır
  - `POST /api/identity/users/{userId}/permissions/grant|revoke` — doğrudan yetki ver / al
- **Yetki yükseltme yok** (Core: `IAccessGrantGuard`): kimse sahip olmadığı yetkiyi veremez, kapsamadığı rolü atayamaz,
  kendi rollerini/yetkilerini değiştiremez; Admin ve User sistem rolüdür (silinmez, adı değişmez); son yönetici kaldırılamaz.
  "Yetki verme yetkisi" de bir yetkidir: Admin, örneğin `identity.users.assign-role`'ü bir "Moderatör" rolüne verebilir;
  Moderatör yalnızca kendi kapsadığı rolleri dağıtabilir.
- **Değişiklik hemen geçerli:** roller ve yetkiler token'a yazılmaz; her istekte (1 dk önbellekli) veritabanından okunur
  (`UseCanPermissionResolution`). Birden fazla sunucuda değişiklik en geç önbellek süresi sonunda yansır.

## Migration

Çözüm klasöründe çalıştır. `dotnet tool restore`, `dotnet-ef`'i projenin sabitlediği sürümle kurar
(`.config/dotnet-tools.json`; EF Core sürümüyle aynı). Migration'lar Persistence projesinde durur, uygulama ayarları
WebAPI'den okunur; ikisi de verilmezse "migrations assembly" hatası alınır.

```bash
dotnet tool restore
dotnet ef migrations add Initial --project src/CanAppTemplate.Persistence --startup-project src/CanAppTemplate.WebAPI
```

Rider'da: Persistence projesine sağ tık → Entity Framework Core → Add Migration (Startup project: WebAPI).

Açılışta veritabanına ne yapılacağı `Database:StartupMode` ile belirlenir:

| Mod | Ne yapar | Nerede |
| --- | --- | --- |
| `Recreate` | Siler, güncel entity'lerden yeniden oluşturur, seed çalışır | Development varsayılanı (entity tasarlarken). Yalnızca Development'ta ve yerel veritabanında çalışır |
| `Migrate` | Bekleyen migration'ları uygular; migration yoksa şemayı oluşturur. Veri korunur | Diğer ortamların varsayılanı |
| `None` | Dokunmaz | Migration'lar ayrı bir adımda (CI) uygulanıyorsa |

İlk migration'ı ekledikten sonra Development'ı da `Migrate` yap; `Recreate` açıkken migration varsa açılışta uyarı yazılır.

## Testler

`tests/CanAppTemplate.Tests` xUnit v3 test projesidir; örnek olarak `Check` kontrollerinin testleri vardır.

```bash
dotnet test                       # çözümdeki bütün testler
```

Kendi entity ve handler testlerini bu projeye ekle. Application ya da WebAPI'yi test etmek için projeyi referans ver;
hazır yardımcılar için `CanFx.Testing` (sahte saat, sahte kullanıcı), `CanFx.Testing.EntityFrameworkCore` (bellek içi
SQLite) ve `CanFx.Testing.AspNetCore` (test kimlik doğrulaması) paketlerini ekle. İstemiyorsan `tests` klasörünü ve
çözüm dosyasındaki `/tests/` bölümünü sil.

## Docker

```bash
docker compose up -d                          # yalnızca veritabanı (uygulama bunu kendisi de yapar)
docker compose --profile app up -d --build    # uygulama da konteynerde → http://localhost:8080/docs
```

Konteynerdeki uygulamanın gizli ayarları kök klasördeki `.env` dosyasından okunur (git'e girmez):
`Security__Jwt__SigningKey=...`, `Security__VerificationCodeKey=...`.

## Postman

Proje `--Postman true` (varsayılan) ile oluşturulduysa, Development'ta her açılışta API Postman'deki AYNI koleksiyona
aktarılır (API değişmediyse istek atılmaz) ve `baseUrl`'li bir ortam hazırlanır. Anahtar olmadan hiçbir şey yapılmaz:

```bash
cd src/CanAppTemplate.WebAPI
dotnet user-secrets set 'Postman:ApiKey' 'PMAK-...'            # Postman → Settings → API keys
dotnet user-secrets set 'Postman:WorkspaceId' '<id>'           # isteğe bağlı
```
