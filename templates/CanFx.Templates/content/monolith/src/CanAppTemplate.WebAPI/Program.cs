using System.Text.Json.Serialization;
using CanFx.Application.Features;
#if (Hangfire)
using CanFx.BackgroundJobs.Hangfire;
#endif
#if (Redis)
using CanFx.Caching.Redis;
#endif
#if (EventBus)
using CanFx.EventBus;
#endif
using CanFx.DevServices;
#if (Kvkk)
using CanFx.Kvkk;
#endif
using CanFx.Localization;
using CanFx.Logging.Serilog;
#if (OpenTelemetry)
using CanFx.Observability.OpenTelemetry;
#endif
using CanFx.Persistence.Database;
using CanFx.Persistence.HealthChecks;
#if (Realtime)
using CanFx.Realtime.SignalR;
#endif
#if (Search)
using CanFx.Search;
#endif
using CanFx.Security.DependencyInjection;
using CanFx.Security.Events;
#if (Passkey)
using CanFx.Security.Passkeys;
#endif
#if (Reporting)
using CanFx.Reporting;
using CanFx.Reporting.AspNetCore;
using CanFx.Reporting.Jobs;
#endif
#if (Settings)
using CanFx.Settings;
using CanFx.Settings.AspNetCore;
#endif
using CanFx.WebApi.Caching;
#if (Captcha)
using CanFx.WebApi.Captcha;
#endif
using CanFx.WebApi.Features;
using CanFx.WebApi.DependencyInjection;
#if (ExternalLogin)
using CanFx.WebApi.ExternalLogin;
#endif
using CanFx.WebApi.HealthChecks;
using CanFx.WebApi.Idempotency;
using CanFx.WebApi.OpenApi;
#if (Postman)
using CanFx.WebApi.Postman;
#endif
using CanFx.WebApi.RateLimiting;
using CanFx.WebApi.RequestLogging;
using CanFx.WebApi.Security;
using CanFx.WebApi.Versioning;
using Microsoft.AspNetCore.HttpOverrides;
using CanAppTemplate.Application;
using CanAppTemplate.Domain.Constants;
using CanAppTemplate.Persistence;
using CanAppTemplate.Persistence.Contexts;
using CanAppTemplate.Infrastructure;
using CanAppTemplate.WebAPI.Localization;
using CanAppTemplate.WebAPI.Security;

WebApplicationBuilder builder = WebApplication.CreateBuilder(args);
IConfiguration config = builder.Configuration;

// ================================================================ servisler

builder.AddCanSerilog(o =>
{
    o.ApplicationName = "CanAppTemplate";
    o.FilePath = config["Logs:FilePath"];
});
#if (OpenTelemetry)

// İz ve metrikler (OTLP): docker compose --profile observability up -d → http://localhost:18888
if (config.GetValue("OpenTelemetry:Enabled", false))
{
    builder.Services.AddCanOpenTelemetry(o =>
    {
        o.ServiceName = "canapptemplate";
        o.ServiceVersion = typeof(Program).Assembly.GetName().Version?.ToString();
        if (config["OpenTelemetry:Endpoint"] is { Length: > 0 } endpoint)
            o.OtlpEndpoint = new Uri(endpoint);
        // TODO(canfxgen): PostgreSQL kullanıyorsan veritabanı izlerini de topla: o.AdditionalSources.Add("Npgsql"); o.AdditionalMeters.Add("Npgsql");
    });
}
#endif

// Diller. Metinler Application'a gömülü: Features/{Özellik}/Localization/*.{dil}.json (hata kodu = özellik.anahtar),
// Localization/fields.{dil}.json (alan adları). Development'ta bir dilde eksik kalan çeviriler açılışta loglanır.
// TODO(canfxgen): Desteklenen dilleri ve varsayılan dili ayarla.
builder.Services.AddCanLocalization(o =>
{
    o.DefaultCulture = "tr";
    o.SupportedCultures = ["tr", "en"];
    o.ResourceAssemblies.Add(typeof(ApplicationServiceRegistration).Assembly);
});

// Geliştirme servisleri (yalnızca Development): veritabanı vb. docker-compose'dan başlatılır; port doluysa sıradaki boş
// port kullanılır ve adres ona göre ayarlanır. Ayarlar appsettings.Development.json → "DevServices". Adresleri okuyan
// kayıtlardan önce kalmalı.
builder.Services.AddCanDevServices(config, builder.Environment);

// Katmanlar
builder.Services.AddApplicationServices();
builder.Services.AddPersistenceServices(config);

// Kimlik: JWT (HttpOnly cookie'de; header'dan okunmaz), e-posta kodları, kurtarma kodları, cihaz bağlama, passkey.
// Anahtarlar user-secrets'ta:
//   dotnet user-secrets set "Security:Jwt:SigningKey" "<en az 32 karakter>"
//   dotnet user-secrets set "Security:VerificationCodeKey" "<en az 32 karakter, JWT anahtarından farklı>"
builder.Services.AddCanSecurity(o =>
{
    config.GetSection("Security:Jwt").Bind(o.Jwt, b => b.ErrorOnUnknownConfiguration = true);
    o.VerificationCodeKey = config["Security:VerificationCodeKey"];
#if (Passkey)

    // Passkey (WebAuthn): bölüm yoksa passkey uçları hiç açılmaz.
    if (config.GetSection("Security:Passkey").Exists())
    {
        o.Passkey = new PasskeyOptions();
        config.GetSection("Security:Passkey").Bind(o.Passkey, b => b.ErrorOnUnknownConfiguration = true);
    }
#endif
});
builder.Services.AddCanSecretProtection();          // TOTP anahtarları veritabanında şifreli
builder.Services.AddCanSecurityEvents();            // log + metrik (veritabanı kaydı Persistence'ta)
builder.Services.AddCanAccessTokenRevocation();     // çıkış / oturum kapatma: access token hemen 401
builder.Services.AddCanWebApi();
builder.Services.AddControllers();
builder.Services.AddCanJwtAuthentication(o => config.GetSection("Security:Cookies").Bind(o, b => b.ErrorOnUnknownConfiguration = true));
builder.Services.AddAuthorization();
#if (ExternalLogin)

// Google / Microsoft / GitHub ile giriş. Anahtarı boş olan sağlayıcı açılmaz; anahtarlar user-secrets'ta.
builder.Services.AddCanExternalLogin(o => o
    .AddGoogle(config["Security:External:Google:ClientId"] ?? "", config["Security:External:Google:ClientSecret"] ?? "")
    .AddMicrosoft(config["Security:External:Microsoft:ClientId"] ?? "", config["Security:External:Microsoft:ClientSecret"] ?? "")
    .AddGitHub(config["Security:External:GitHub:ClientId"] ?? "", config["Security:External:GitHub:ClientSecret"] ?? ""));
#endif

builder.Services.AddDataProtection();
builder.Services.AddDistributedMemoryCache();       // Redis varsa AddCanRedisCache bunun yerine geçer
#if (TwoFactor)
builder.Services.AddSingleton<TwoFactorCookie>();
#endif
#if (Passkey)
builder.Services.AddSingleton<PasskeyCeremonyStore>();
#endif
builder.Services.AddSingleton<ClientInfoFactory>();
builder.Services.AddHttpContextAccessor();
#if (Settings)

// Ayarlar: gizli değerler (IsSecret) veritabanında Data Protection ile şifreli.
builder.Services.AddCanSettings(s => s.UseDataProtection());
#endif

// Dış servisler (Infrastructure): ayarı boş olan yerel karşılığıyla çalışır.
InfrastructureStatus infrastructure = builder.Services.AddInfrastructureServices(config);
#if (Reporting)

// Rapor işleri: kuyruklu dışa aktarma (/api/reporting/exports) ve zamanlanmış e-posta gönderimi (/subscriptions).
// İşler isteyen kullanıcının adına çalışır (yetki ve satır süzgeçleri korunur): kimlik kayıtlarından sonra kalmalı.
builder.Services.AddCanReporting().AddReportJobs(o => o.MailFrom = config["Mail:From"]);
#endif
// canfxgen:webapi-services

// HTTP: hız sınırı, idempotency, çıktı önbelleği + ETag + sıkıştırma, API sürümleri, OpenAPI.
builder.Services.AddCanRateLimiting(o => config.GetSection("RateLimiting").Bind(o, b => b.ErrorOnUnknownConfiguration = true));
builder.Services.AddCanIdempotency();
#if (Captcha)
// Bot koruması (giriş, kayıt, şifre sıfırlama uçlarında [RequireCaptcha]): appsettings → Captcha. Enabled: false iken uçlar doğrudan çalışır.
builder.Services.AddCanCaptcha(o => config.GetSection("Captcha").Bind(o));
#endif
builder.Services.AddCanHttpCaching();
builder.Services.AddCanApiVersioning(o =>
{
    o.Add(new ApiVersionInfo(1));
    o.DefaultVersion = 1;
    // Sürümsüz uçlar (kimlik ve altyapı). Uygulama uçları /api/v1/... altındadır.
    foreach (string path in new[] { "/api/auth", "/api/identity", "/api/sessions", "/api/features", "/api/settings", "/api/reporting" })
        o.UnversionedPaths.Add(path);
});
builder.Services.AddCanOpenApi(o =>
{
    o.Title = "CanAppTemplate API";
    // TODO(canfxgen): API açıklamasını yaz.
    o.Description = "CanAppTemplate API (CanFx).";
});
#if (Postman)
// Postman (yalnızca Development): API koleksiyonu her açılışta güncellenir. Anahtar user-secrets'ta:
//   dotnet user-secrets set "Postman:ApiKey" "PMAK-..."      (yoksa hiçbir şey yapılmaz)
builder.Services.AddCanPostmanSync(config);
#endif
builder.Services.AddCanFeatureFlags(config.GetSection("Features"));
#if (Kvkk)
// KVKK hatırlatıcısı: yalnızca Production'da, açılışta log'a tek bir uyarı yazar (gözden geçirilmemiş konular). Davranışı
// değiştirmez, hukuki görüş değildir. Gözden geçirdiğin konuyu appsettings → Kvkk:Acknowledged altında kapat.
builder.Services.AddCanKvkkAdvisor(o => o.Bind(config.GetSection("Kvkk")));
#endif

// İsteğe bağlı (varsayılan KAPALI): istek aktivite logu, güvenlik başlıkları, CORS, CSRF.
bool activityLog = config.GetValue("RequestActivityLog:Enabled", false);
if (activityLog)
{
    builder.Services.AddCanRequestActivityLog(o => config.GetSection("RequestActivityLog").Bind(o));
    builder.Services.AddRequestActivityStore();
}

bool securityHeaders = config.GetValue("BrowserSecurity:SecurityHeaders", false);
if (securityHeaders)
    builder.Services.AddCanSecurityHeaders();

string[] corsOrigins = config.GetSection("BrowserSecurity:CorsOrigins").Get<string[]>() ?? [];
if (corsOrigins.Length > 0)
{
    builder.Services.AddCanCors(o =>
    {
        foreach (string origin in corsOrigins)
            o.AllowedOrigins.Add(origin);
    });
}

bool csrf = config.GetValue("BrowserSecurity:Csrf", false);
if (csrf)
    builder.Services.AddCanCsrfProtection();

// Reverse proxy (nginx, ön yüz sunucusu) arkasında gerçek IP ve şema. Varsayılan olarak yalnızca aynı makinedeki
// (loopback) proxy'ye güvenilir; başka makinedeki proxy için KnownProxies'e adresini ekle.
builder.Services.Configure<ForwardedHeadersOptions>(o => o.ForwardedHeaders = ForwardedHeaders.XForwardedFor | ForwardedHeaders.XForwardedProto);

// Sağlık: /health/live ve /health/ready.
IHealthChecksBuilder health = builder.Services.AddHealthChecks().AddCanDbContextCheck<BaseDbContext>();
#if (EventBus)
health.AddCanOutboxCheck<BaseDbContext>();
if (infrastructure.BrokerEnabled)
    health.AddCanEventBusCheck();
#endif
#if (Redis)
if (infrastructure.Redis is not null)
    health.AddCanRedisCheck();
#endif
#if (Hangfire)
if (infrastructure.HangfireEnabled)
    health.AddCanHangfireCheck();
#endif

builder.Services.ConfigureHttpJsonOptions(o => o.SerializerOptions.Converters.Add(new JsonStringEnumConverter()));

// ================================================================ uygulama

WebApplication app = builder.Build();

app.Services.UseLocalizedFieldNames();  // doğrulama mesajlarında alan adları isteğin dilinde

// Geliştirme servisleri her şeyden önce ayağa kalksın (veritabanı, arama ...). Development dışında hiçbir şey yapmaz.
await app.Services.StartCanDevServicesAsync();
#if (Search)

// Arama dizinleri veriden ÖNCE eşlemesiyle kurulur; arama motoruna ulaşılamazsa uygulama yine açılır.
try
{
    await app.Services.EnsureCanSearchIndexesAsync();
}
catch (SearchException ex)
{
    app.Logger.LogWarning(ex, "Arama dizini kurulamadı; arama çalışmayabilir.");
}
#endif

// Veritabanı: Database:StartupMode = Migrate | Recreate | None (Recreate yalnızca Development'ta).
await app.Services.InitializeDatabaseAsync(
    config.GetValue("Database:StartupMode", DatabaseStartupMode.Migrate),
    app.Environment.IsDevelopment());

app.UseForwardedHeaders();
app.UseCanRequestLogging();             // her isteğe tek özet satırı: en dışta (gerçek durum kodu)
if (securityHeaders)
    app.UseCanSecurityHeaders();
app.UseCanRequestLocalization();        // ?culture=en → cookie → Accept-Language
app.UseCanExceptionHandler();           // hatalar → ProblemDetails

if (!app.Environment.IsDevelopment())
    app.UseHttpsRedirection();

app.UseCanApiVersioning();              // /api/... → /api/v1/... (UseRouting)
if (corsOrigins.Length > 0)
    app.UseCanCors();
if (csrf)
    app.UseCanCsrfProtection();

app.UseAuthentication();
app.UseCanAccessTokenRevocation();      // çıkış yapılmış / kapatılmış oturumun token'ı
#if (MultiTenancy)
app.UseCanTenantResolution();           // token'daki (cookie) tenant_id → aktif tenant
#endif
app.UseCanSecurityStampValidation();    // şifre/2FA değişti: eski token'lar 401
app.UseCanPermissionResolution();       // roller / yetkiler token'dan değil veritabanından (önbellekli): değişiklik hemen geçerli
app.UseCanLogEnrichment();              // loglara UserId / TenantId
app.UseCanRateLimiting();
#if (Captcha)
app.UseCanCaptcha();                    // [RequireCaptcha] uçlarında X-Captcha-Token doğrulaması
#endif
app.UseAuthorization();
if (activityLog)
    app.UseCanRequestActivityLog();
app.UseCanHttpCaching();
app.UseCanIdempotency();

app.MapCanOpenApi();                    // /openapi/v1.json + /docs (yalnızca Development)
app.MapCanHealthChecks();               // /health/live, /health/ready
app.MapControllers();                   // Controllers: /api/auth, /api/auth/account, /api/v1/{çoğul}
#if (ExternalLogin)
app.MapExternalLoginEndpoints();        // /api/auth/external/...
#endif
app.MapCanSessions("/api/sessions").RequireAuthorization(); // aktif oturumlar, "diğer cihazlardan çıkış"
app.MapCanFeatures("/api/features");
#if (Settings)
app.MapCanSettings("/api/settings", o => o.AdminRole = Roles.Admin);
#endif
#if (Reporting)
app.MapCanReporting("/api/reporting", o => o.AdminRole = Roles.Admin); // kaynaklar, çalıştır, dışa aktar, kayıtlı raporlar, belge raporları
app.MapCanReportingUi("/reporting");   // hazır sayfalar: /reporting (görüntüleyici, tasarımcı, pivot, gösterge paneli); giriş ister
#endif
app.MapFallback("/api/{**path}", () => TypedResults.NotFound()).ExcludeFromDescription(); // bilinmeyen API adresleri 404
#if (Realtime)
app.MapCanRealtimeHub("/hubs/notifications");
#endif
#if (Hangfire)

if (infrastructure.HangfireEnabled)
    app.MapCanHangfireDashboard("/hangfire", Roles.Admin);
#endif

await app.RunAsync();

/// <summary>Entegrasyon testleri için (<c>WebApplicationFactory&lt;Program&gt;</c>).</summary>
public partial class Program;
