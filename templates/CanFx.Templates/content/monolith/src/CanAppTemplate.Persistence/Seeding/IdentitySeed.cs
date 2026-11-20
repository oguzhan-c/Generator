#if (MultiTenancy)
using CanFx.Application;
#endif
using CanFx.Security.EntityFrameworkCore;
using Microsoft.Extensions.Configuration;
using Microsoft.Extensions.DependencyInjection;
using CanAppTemplate.Application.Services.OperationClaims;
using CanAppTemplate.Application.Services.Users;
using CanAppTemplate.Domain.Constants;
using CanAppTemplate.Domain.Entities;
using CanAppTemplate.Domain.Identity;

namespace CanAppTemplate.Persistence.Seeding;

/// <summary>
/// Kimlik başlangıç verisi: yetki kataloğu (<see cref="AppOperationClaims"/>), sistem rolleri, başlangıç yetkileri ve
/// yönetici hesabı. EF Core'un seed kancasıyla çalışır (<c>UseCanIdentitySeeding</c>, BaseDbContext ayarında):
/// açılıştaki migration, <c>dotnet ef database update</c> ve migration bundle'ı aynı kodu çalıştırır.
/// İdempotent: eksikler eklenir, var olana dokunulmaz; yönetim uçlarından geri alınan yetki geri gelmez.
/// </summary>
internal static class IdentitySeed
{
    public static IServiceCollection AddIdentitySeed(this IServiceCollection services, IConfiguration configuration)
    {
        var seed = new SeedOptions();
        configuration.GetSection("Seed").Bind(seed, b => b.ErrorOnUnknownConfiguration = true);

        return services.AddCanIdentitySeed<AppUser, IdentityKey>(o =>
        {
            o.Permissions = AppOperationClaims.All;
            o.Roles = Roles.All;
            o.RoleGrants = AppOperationClaims.RoleGrants;
            o.NewId = IdentityKeys.New;
            o.DatabaseGeneratedIds = IdentityKeys.IsDatabaseGenerated;
            o.AdminEmail = seed.AdminEmail;
            o.AdminPassword = seed.AdminPassword;
            o.AdminRole = Roles.Admin;
            o.CreateAdmin = (email, passwordHash) => AppUserService.Create(email, "Platform", "Yöneticisi", passwordHash).ThrowIfFailure();
#if (MultiTenancy)
            // Kimlik tabloları host'ta: kendi veritabanı olan tenant'ların migration'ında çalışmaz.
            o.RunWhen = sp => sp.GetService<ICurrentTenant>()?.Id is null;
#endif
        });

        // TODO(canfxgen): Geliştirme için sahte veri: canfxgen generate fake-data <Entity> (Rider: entity → CanFx → Fake Data...).
        // Değerler CanFx.FakeData ile üretilir ve EF Core HasData ile migration'a yazılır.
    }
}
