using System.Globalization;
using System.Text;
using System.Text.RegularExpressions;
using CanFx.FakeData;
using Microsoft.CodeAnalysis;
using Microsoft.CodeAnalysis.CSharp;
using Microsoft.CodeAnalysis.CSharp.Syntax;

namespace CanFx.Generator.Engine;

/// <summary><c>canfxgen generate fake-data</c> seçenekleri.</summary>
public sealed class FakeDataOptions
{
    /// <summary>Kayıt sayısı. Verilmezse var olan dosyadaki, o da yoksa 20.</summary>
    public int? Count { get; init; }

    /// <summary>Tohum: aynı tohum her zaman aynı veriyi üretir. Verilmezse var olan dosyadaki, o da yoksa <see cref="Fake.DefaultSeed"/>.</summary>
    public ulong? Seed { get; init; }

    /// <summary>Alan → veri türü (<c>Price(50, 5000)</c>; türler <see cref="FakeKinds.All"/>, ilişkiler için <c>Related</c>). Yazılmayanlar tahmin edilir.</summary>
    public IReadOnlyDictionary<string, string>? Kinds { get; init; }

    /// <summary>Sayısal anahtarlarda ilk Id. Uygulamanın eklediği kayıtlarla çakışmasın diye yüksek başlar.</summary>
    public long StartId { get; init; } = FakeDataGenerator.DefaultStartId;

    public string? Plural { get; init; }
}

/// <summary>Sahte veri diyaloğu için bir alan.</summary>
/// <param name="Name">Alan adı.</param>
/// <param name="Type">C# tipi (<c>string?</c>).</param>
/// <param name="Nullable">Boş olabilir mi.</param>
/// <param name="Kind">Seçili tür (<c>Price(50, 5000)</c>) ya da <c>Related</c>.</param>
/// <param name="EnumValues">Enum ise değerleri.</param>
/// <param name="Related">İlişkili entity (<c>CategoryId</c> → <c>Category</c>).</param>
/// <param name="RelatedReady">İlişkili entity'nin sahte verisi var mı (yoksa önce o üretilmeli).</param>
/// <param name="Unique">Benzersiz index ya da benzersiz tür: değerler tekrar etmez.</param>
/// <param name="MaxLength">Uzunluk sabiti (<c>NameMaxLength</c>) varsa değeri.</param>
public sealed record FakeDataField(
    string Name, string Type, bool Nullable, string Kind, IReadOnlyList<string> EnumValues, string? Related, bool RelatedReady, bool Unique, int? MaxLength);

/// <summary>Entity'nin sahte veri durumu: alanlar, türler, var olan dosyanın ayarları ve önizleme kayıtları.</summary>
public sealed record FakeDataDescription(
    string Entity,
    string File,
    bool Exists,
    int Count,
    ulong Seed,
    IReadOnlyList<FakeDataField> Fields,
    IReadOnlyList<FakeKindInfo> Kinds,
    IReadOnlyList<string> Skipped,
    IReadOnlyList<IReadOnlyDictionary<string, string?>> Preview,
    IReadOnlyList<string> Warnings);

/// <summary>
/// Entity'ye özel sahte veri: değerler <see cref="CanFx.FakeData"/> ile ÜRETİM ANINDA hesaplanır ve sabit değer olarak
/// <c>{Entity}FakeData.cs</c>'e yazılır; <c>{Entity}Configuration</c>'da <c>builder.HasData(...)</c> ile migration'a girer.
/// Aynı tohum ve ayarlar her zaman aynı dosyayı üretir (migration'lar boşuna değişmez); her alan (tohum, entity, sıra, alan)
/// üzerinden ayrı üretildiği için bir alanın türünü değiştirmek diğerlerini değiştirmez.
/// </summary>
public static partial class FakeDataGenerator
{
    public const long DefaultStartId = 1_000_001;

    public const int DefaultCount = 20;

    private const string Marker = "// canfxgen:fake-data ";

    /// <summary>Başka alana bakan türler: o alanlar önce üretilir.</summary>
    private static readonly string[] DependentKinds = ["Slug", "Email", "UserName", "District", "ZipCode", "Landline"];

    /// <summary>Doğası gereği benzersiz olması beklenen türler (index olmasa da tekrar etmesin).</summary>
    private static readonly string[] UniqueKinds = ["Email", "UserName", "Slug", "Sku", "Barcode", "Iban", "GuidV7", "Guid"];

    /// <summary>Yazılmayan audit / sistem alanları.</summary>
    private static readonly string[] SystemFields = ["TenantId", "ConcurrencyStamp", "RowVersion", "SecurityStamp"];

    // ------------------------------------------------------------------ dosyalar

    public static string FilePath(SolutionLayout layout, string entity) =>
        Path.Combine(layout.Persistence, "EntityConfigurations", "FakeData", $"{entity}FakeData.cs");

    private static string ConfigurationPath(SolutionLayout layout, string entity) =>
        Path.Combine(layout.Persistence, "EntityConfigurations", $"{entity}Configuration.cs");

    // ------------------------------------------------------------------ plan

    public static GenerationPlan Plan(SolutionLayout layout, EntityModel entity, FakeDataOptions? options = null)
    {
        ArgumentNullException.ThrowIfNull(layout);
        ArgumentNullException.ThrowIfNull(entity);
        Built built = Build(layout, entity, options ?? new FakeDataOptions());

        var plan = new GenerationPlan();
        string file = FilePath(layout, entity.Name);
        if (File.Exists(file))
            plan.Edit(file, "sahte veri yeniden üretildi", _ => new InjectResult(built.Source.ReplaceLineEndings("\n"), null));
        else
            plan.AddFile(file, built.Source);
        plan.Edit(ConfigurationPath(layout, entity.Name), $"builder.HasData({entity.Name}FakeData.Items)", text => AddHasData(text, entity.Name));
        return plan;
    }

    /// <summary>Sahte veriyi kaldırır: dosya silinir, Configuration'daki <c>HasData</c> satırı çıkarılır (sonra migration ekle).</summary>
    public static GenerationPlan Remove(SolutionLayout layout, EntityModel entity)
    {
        ArgumentNullException.ThrowIfNull(layout);
        ArgumentNullException.ThrowIfNull(entity);
        string file = FilePath(layout, entity.Name);
        if (!File.Exists(file))
            throw new GeneratorException($"{entity.Name} için sahte veri yok ({Path.GetRelativePath(layout.Root, file)}).");

        var plan = new GenerationPlan();
        plan.Delete(file);
        plan.Edit(ConfigurationPath(layout, entity.Name), $"builder.HasData({entity.Name}FakeData.Items) kaldırıldı", text => RemoveHasData(text, entity.Name));
        return plan;
    }

    /// <summary>Diyaloğun açılış durumu (ya da verilen ayarlarla önizleme).</summary>
    public static FakeDataDescription Describe(SolutionLayout layout, EntityModel entity, FakeDataOptions? options = null, int previewCount = 5)
    {
        ArgumentNullException.ThrowIfNull(layout);
        ArgumentNullException.ThrowIfNull(entity);
        options ??= new FakeDataOptions();
        string file = FilePath(layout, entity.Name);
        Context context = ContextOf(layout, entity, options);

        var warnings = new List<string>(context.Warnings);
        IReadOnlyList<IReadOnlyDictionary<string, string?>> preview = [];
        try
        {
            preview = Rows(context, Math.Min(previewCount, context.Count))
                .Select(r => (IReadOnlyDictionary<string, string?>)r.ToDictionary(p => p.Key, p => Display(p.Value), StringComparer.Ordinal))
                .ToList();
        }
        catch (GeneratorException exception)
        {
            warnings.Add(exception.Message);
        }

        List<FakeDataField> fields = context.Fields.Select(f => new FakeDataField(
            f.Property.Name, f.Property.Type, f.Property.IsNullable, f.Kind, f.EnumValues, f.Related, f.RelatedIds is not null, f.Unique, f.MaxLength)).ToList();
        return new FakeDataDescription(entity.Name, Path.GetRelativePath(layout.Root, file).Replace('\\', '/'), File.Exists(file), context.Count, context.Seed,
            fields, FakeKinds.All, context.Skipped, preview, warnings);
    }

    /// <summary><c>Name=ProductName; Price=Price(50, 5000)</c> → sözlük (parantez ve tırnak içindeki ';' bölmez).</summary>
    public static Dictionary<string, string> ParseKinds(string text)
    {
        ArgumentNullException.ThrowIfNull(text);
        var result = new Dictionary<string, string>(StringComparer.Ordinal);
        foreach (string pair in SplitTopLevel(text, ';'))
        {
            int equals = pair.IndexOf('=', StringComparison.Ordinal);
            if (equals <= 0)
                continue;
            string name = pair[..equals].Trim();
            string kind = pair[(equals + 1)..].Trim();
            if (name.Length > 0 && kind.Length > 0)
                result[name] = kind;
        }

        return result;
    }

    // ------------------------------------------------------------------ bağlam

    private sealed record Field(
        EntityProperty Property, string Kind, IReadOnlyList<string> EnumValues, string? Related, IReadOnlyList<string>? RelatedIds, bool Unique, int? MaxLength)
    {
        public bool IsEnum => Property.Kind == PropertyKind.Enum;
    }

    private sealed record Context(
        EntityModel Entity, string Root, int Count, ulong Seed, long StartId, IReadOnlyList<Field> Fields, IReadOnlyList<string> Skipped,
        IReadOnlyList<string> Warnings, IReadOnlyDictionary<string, string> Kinds, IReadOnlyList<string> Usings);

    private sealed record Built(string Source, Context Context);

    private static Context ContextOf(SolutionLayout layout, EntityModel entity, FakeDataOptions options)
    {
        if (entity.IdType is not ("Guid" or "int" or "Int32" or "long" or "Int64"))
            throw new GeneratorException($"{entity.Name}: anahtar tipi {entity.IdType} desteklenmiyor (Guid, int, long).");
        if (options.Count is <= 0)
            throw new GeneratorException("Kayıt sayısı pozitif olmalı.");

        string file = FilePath(layout, entity.Name);
        (int? savedCount, ulong? savedSeed, Dictionary<string, string> savedKinds) = ReadMarker(file);
        int count = options.Count ?? savedCount ?? DefaultCount;
        ulong seed = options.Seed ?? savedSeed ?? Fake.DefaultSeed;

        string entityText = File.ReadAllText(entity.FilePath);
        string configuration = ConfigurationPath(layout, entity.Name);
        HashSet<string> uniqueIndexes = File.Exists(configuration)
            ? UniqueIndex().Matches(WithoutComments(File.ReadAllText(configuration))).Select(m => m.Groups["member"].Value).ToHashSet(StringComparer.Ordinal)
            : [];
        HashSet<string> entities = EntityReader.List(layout).Select(e => e.Name).ToHashSet(StringComparer.Ordinal);

        var warnings = new List<string>();
        var skipped = new List<string>();
        var fields = new List<Field>();
        var kinds = new Dictionary<string, string>(StringComparer.Ordinal);
        var usings = new SortedSet<string>(StringComparer.Ordinal);

        // İlişki: {Entity}Id (CategoryId → Category) ya da navigation'ın adı + Id (VariantId + ProductVariant Variant).
        Dictionary<string, string> navigations = entity.Properties
            .Where(p => p.Kind == PropertyKind.Complex && entities.Contains(p.BareType))
            .GroupBy(p => p.Name, StringComparer.Ordinal)
            .ToDictionary(g => g.Key, g => g.First().BareType, StringComparer.Ordinal);

        foreach (EntityProperty property in entity.Properties)
        {
            if (property.Name == "Id")
                continue;
            if (property.Kind is PropertyKind.Collection)
                continue;
            if (navigations.ContainsKey(property.Name))
                continue;   // navigation: ilişki {Ad}Id alanıyla yazılır
            if (property.Kind is PropertyKind.Complex || !property.HasSetter || SystemFields.Contains(property.Name))
            {
                skipped.Add(property.Name);
                continue;
            }

            IReadOnlyList<string> enumValues = [];
            if (property.Kind == PropertyKind.Enum && EnumOf(layout, property.BareType) is { } info)
            {
                enumValues = info.Values;
                usings.Add(info.Namespace);
            }
            string? prefix = property.Name.Length > 2 && property.Name.EndsWith("Id", StringComparison.Ordinal) ? property.Name[..^2] : null;
            string? related = prefix is null ? null
                : navigations.TryGetValue(prefix, out string? navigationType) ? navigationType
                : entities.Contains(prefix) ? prefix
                : null;
            bool selfReference = related == entity.Name;
            if (selfReference)
                warnings.Add($"{property.Name}: {entity.Name}'in kendisine bağlı (ağaç); sahte veride boş bırakılır. Gerekirse kayıtlar oluştuktan sonra API'den bağla.");
            IReadOnlyList<string>? relatedIds = related is null || selfReference ? null : ReadIds(FilePath(layout, related));

            string kind = options.Kinds?.GetValueOrDefault(property.Name)
                ?? savedKinds.GetValueOrDefault(property.Name)
                ?? (selfReference ? (property.IsNullable ? "Null" : "Related")
                    : related is not null ? "Related"
                    : FakeKinds.Guess(property.Name, property.BareType, enumValues));
            if (kind == "Related" && selfReference && !property.IsNullable)
                throw new GeneratorException($"{entity.Name}.{property.Name}: kendine zorunlu ilişki sahte veriyle doldurulamaz; alanı nullable yap ya da kaydı elle yaz.");
            if (kind == "Related" && related is null)
                throw new GeneratorException($"{entity.Name}.{property.Name}: 'Related' yalnızca ilişki alanlarında ({{Entity}}Id) kullanılır.");
            if (kind != "Related" && !FakeKinds.IsKnown(kind))
                throw new GeneratorException($"{entity.Name}.{property.Name}: bilinmeyen veri türü '{kind}'. Türler: canfxgen generate fake-data --kinds-list");
            if (kind == "Related" && relatedIds is null && !property.IsNullable)
                warnings.Add($"{property.Name}: önce {related} için sahte veri üret (canfxgen generate fake-data {related}).");

            int? maxLength = property.IsString && MaxLengthValue(entityText, property.Name) is { } max ? max : null;
            bool unique = uniqueIndexes.Contains(property.Name) || UniqueKinds.Contains(FakeKinds.Parse(kind == "Related" ? "Fixed" : kind).Name, StringComparer.OrdinalIgnoreCase);
            fields.Add(new Field(property, kind, enumValues, related, relatedIds, unique, maxLength));
            kinds[property.Name] = kind;
        }

        if (entity.IsMultiTenant)
            warnings.Add($"{entity.Name} tenant'a ait: HasData kayıtlarında TenantId boş kalır (host verisi). Tenant'lara ait sahte veri gerekiyorsa TenantId'yi dosyada elle ver.");
        if (skipped.Count > 0)
            warnings.Add($"Yazılmayan alanlar: {string.Join(", ", skipped)} (value object, sistem alanı ya da setter'ı yok). Zorunluysa dosyaya elle ekle.");

        return new Context(entity, layout.RootNamespace, count, seed, options.StartId, fields, skipped, warnings, kinds, [.. usings.Where(u => u.Length > 0)]);
    }

    // ------------------------------------------------------------------ üretim

    private static Built Build(SolutionLayout layout, EntityModel entity, FakeDataOptions options)
    {
        Context context = ContextOf(layout, entity, options);
        List<Dictionary<string, Value>> rows = Rows(context, context.Count);
        string E = entity.Name;

        var lines = new StringBuilder();
        foreach (Dictionary<string, Value> row in rows)
            lines.Append("        new { ").AppendJoin(", ", row.Select(p => $"{p.Key} = {p.Value.Literal}")).Append(" },\n");

        string kinds = string.Join(" | ", context.Kinds.Select(k => $"{k.Key}={k.Value}"));
        string marker = $"{Marker}count={context.Count}; seed={context.Seed.ToString(CultureInfo.InvariantCulture)}; kinds={kinds}";
        string usings = context.Usings.Count == 0 ? string.Empty : string.Concat(context.Usings.Select(u => $"using {u};\n")) + "\n";
        string notes = context.Warnings.Count == 0 ? string.Empty
            : string.Concat(context.Warnings.Select(w => $"\n// Not: {w}"));
        string source = $$"""
            // canfxgen ile üretildi (generate fake-data {{E}}). Yeniden üretince bu dosyanın üzerine yazılır.
            {{marker}}{{notes}}
            {{usings}}namespace {{context.Root}}.Persistence.EntityConfigurations;

            /// <summary>
            /// {{E}} SAHTE verisi (geliştirme): {{context.Count}} kayıt, CanFx.FakeData ile üretildi (tohum {{context.Seed.ToString(CultureInfo.InvariantCulture)}}).
            /// {{E}}Configuration'da <c>builder.HasData(Items)</c> ile migration'a yazılır ve migration'la HER ORTAMA gider:
            /// yayından önce kaldır (canfxgen generate fake-data {{E}} --remove) ve yeni migration ekle.
            /// Değerler sabittir: yeniden üretmek aynı ayarlarla aynı dosyayı verir; Id'ler sıraya bağlıdır (kayıt sayısını
            /// azaltmak, bu kayıtlara bağlı başka sahte verinin ilişkisini koparabilir).
            /// </summary>
            internal static class {{E}}FakeData
            {
                public static readonly object[] Items =
                [
            {{lines.ToString().TrimEnd('\n')}}
                ];
            }

            """;
        return new Built(source, context);
    }

    private sealed record Value(object? Raw, string Literal);

    private static List<Dictionary<string, Value>> Rows(Context context, int count)
    {
        string E = context.Entity.Name;
        var fake = new Fake(context.Seed);
        List<Field> ordered = [.. context.Fields.Where(f => !IsDependent(f)), .. context.Fields.Where(IsDependent)];
        var seen = context.Fields.Where(f => f.Unique).ToDictionary(f => f.Property.Name, _ => new HashSet<string>(StringComparer.OrdinalIgnoreCase), StringComparer.Ordinal);

        var rows = new List<Dictionary<string, Value>>(count);
        bool softDelete = context.Entity.IsSoftDeletable && context.Fields.All(f => f.Property.Name != "IsDeleted");
        for (int i = 0; i < count; i++)
        {
            var row = new FakeRow(i);
            var values = new Dictionary<string, Value>(StringComparer.Ordinal) { ["Id"] = IdValue(context, fake, i) };

            foreach (Field field in ordered)
            {
                object? raw = Generate(context, fake, field, row, i, seen.GetValueOrDefault(field.Property.Name));
                row.Set(field.Property.Name, raw);
                values[field.Property.Name] = new Value(raw, Literal(context, field, raw));
            }

            if (context.Entity.IsAudited)
            {
                DateTimeOffset created = fake.For(E, i, "CreatedAt").Date.Past(365);
                values["CreatedAt"] = new Value(created, DateLiteral(created, "DateTimeOffset"));
            }

            // Soft delete (FullAudited / ISoftDeletable): IsDeleted zorunlu bool; HasData anonim nesnede verilmezse EF
            // "no value was provided for the required property 'IsDeleted'" ile model doğrulamasında düşer.
            if (softDelete)
                values["IsDeleted"] = new Value(false, "false");

            // Alan sırası entity'deki gibi (Id ilk).
            var keys = new List<string> { "Id" };
            keys.AddRange(context.Fields.Select(f => f.Property.Name));
            if (context.Entity.IsAudited)
                keys.Add("CreatedAt");
            if (softDelete)
                keys.Add("IsDeleted");
            rows.Add(keys.ToDictionary(k => k, k => values[k], StringComparer.Ordinal));
        }

        return rows;
    }

    private static bool IsDependent(Field field) =>
        DependentKinds.Contains(FakeKinds.Parse(field.Kind == "Related" ? "Fixed" : field.Kind).Name, StringComparer.OrdinalIgnoreCase);

    private static Value IdValue(Context context, Fake fake, int index)
    {
        if (context.Entity.IdType == "Guid")
        {
            Guid id = fake.For(context.Entity.Name, index, "Id").Identifiers.GuidV7();
            return new Value(id, $"Guid.Parse(\"{id}\")");
        }

        long number = context.StartId + index;
        string text = number.ToString(CultureInfo.InvariantCulture);
        return new Value(number, context.Entity.IdType is "long" or "Int64" ? text + "L" : text);
    }

    private static object? Generate(Context context, Fake fake, Field field, FakeRow row, int index, HashSet<string>? seen)
    {
        string E = context.Entity.Name;
        string name = field.Property.Name;

        if (field.Kind == "Related")
        {
            if (field.RelatedIds is null or { Count: 0 })
            {
                if (field.Property.IsNullable)
                    return null;
                throw new GeneratorException($"{E}.{name}: {field.Related} için sahte veri yok; önce onu üret (canfxgen generate fake-data {field.Related}).");
            }

            return new RelatedId(fake.For(E, index, name).Random.Pick(field.RelatedIds));
        }

        object? value = null;
        for (int attempt = 0; attempt < 25; attempt++)
        {
            Fake scoped = attempt == 0 ? fake.For(E, index, name) : fake.For(E, index, $"{name}#{attempt}");
            try
            {
                value = Convert(field, FakeKinds.Generate(field.Kind, scoped, row));
            }
            catch (Exception exception) when (exception is FormatException or InvalidCastException or OverflowException or ArgumentException)
            {
                throw new GeneratorException($"{E}.{name} ({field.Property.Type}): '{field.Kind}' türü kullanılamadı: {exception.Message}");
            }

            if (value is string text && field.MaxLength is { } max && text.Length > max)
                value = text[..max].TrimEnd();
            if (seen is null || value is null || seen.Add(Display(value) ?? string.Empty))
                return value;
        }

        // Benzersiz değer bulunamadı (ör. küçük bir listeden seçiliyor): metinse sıra eklenir.
        if (value is string last)
        {
            string suffix = "-" + (index + 1).ToString(CultureInfo.InvariantCulture);
            string unique = field.MaxLength is { } max && last.Length + suffix.Length > max ? last[..Math.Max(0, max - suffix.Length)] + suffix : last + suffix;
            seen!.Add(unique);
            return unique;
        }

        throw new GeneratorException($"{E}.{name}: '{field.Kind}' ile {context.Count} benzersiz değer üretilemedi; türü değiştir ya da kayıt sayısını azalt.");
    }

    private sealed record RelatedId(string Literal);

    private static object? Convert(Field field, object? raw)
    {
        if (raw is null)
        {
            if (field.Property.IsNullable)
                return null;
            if (field.Property.IsString)
                return string.Empty;
            throw new FormatException("boş değer üretti ama alan boş olamaz");
        }

        if (field.IsEnum)
        {
            string text = System.Convert.ToString(raw, CultureInfo.InvariantCulture)!.Trim();
            if (field.EnumValues.Count > 0 && !field.EnumValues.Contains(text, StringComparer.Ordinal))
                throw new FormatException($"'{text}' {field.Property.BareType} değeri değil ({string.Join(", ", field.EnumValues)})");
            return new EnumValue(text);
        }

        return field.Property.BareType switch
        {
            "TimeOnly" => raw is DateTimeOffset d ? TimeOnly.FromDateTime(d.UtcDateTime) : TimeOnly.Parse(System.Convert.ToString(raw, CultureInfo.InvariantCulture)!, CultureInfo.InvariantCulture),
            "byte" or "Byte" => System.Convert.ToByte(raw, CultureInfo.InvariantCulture),
            _ => FakeKinds.ConvertTo(raw, field.Property.BareType),
        };
    }

    private sealed record EnumValue(string Name);

    // ------------------------------------------------------------------ literal

    private static string Literal(Context context, Field field, object? value)
    {
        string type = field.Property.BareType;
        return value switch
        {
            null => $"({type}?)null",
            RelatedId id => id.Literal,
            EnumValue e => $"{type}.{e.Name}",
            string s => SymbolDisplay.FormatLiteral(s, quote: true),
            bool b => b ? "true" : "false",
            int n => n.ToString(CultureInfo.InvariantCulture),
            long n => n.ToString(CultureInfo.InvariantCulture) + "L",
            short n => $"(short){n.ToString(CultureInfo.InvariantCulture)}",
            byte n => $"(byte){n.ToString(CultureInfo.InvariantCulture)}",
            decimal n => n.ToString(CultureInfo.InvariantCulture) + "m",
            double n => n.ToString("R", CultureInfo.InvariantCulture) + "d",
            float n => n.ToString("R", CultureInfo.InvariantCulture) + "f",
            Guid g => $"Guid.Parse(\"{g}\")",
            DateTimeOffset d => DateLiteral(d, "DateTimeOffset"),
            DateTime d => DateLiteral(new DateTimeOffset(DateTime.SpecifyKind(d, DateTimeKind.Utc)), "DateTime"),
            DateOnly d => $"new DateOnly({d.Year}, {d.Month}, {d.Day})",
            TimeOnly t => $"new TimeOnly({t.Hour}, {t.Minute}, {t.Second})",
            _ => throw new GeneratorException($"{context.Entity.Name}.{field.Property.Name}: {value.GetType().Name} değeri yazılamıyor."),
        };
    }

    private static string DateLiteral(DateTimeOffset d, string type)
    {
        d = d.ToUniversalTime();
        string parts = $"{d.Year}, {d.Month}, {d.Day}, {d.Hour}, {d.Minute}, {d.Second}";
        return type == "DateTime" ? $"new DateTime({parts}, DateTimeKind.Utc)" : $"new DateTimeOffset({parts}, TimeSpan.Zero)";
    }

    private static string? Display(object? value) => value switch
    {
        null => null,
        RelatedId id => QuotedArgument().Match(id.Literal) is { Success: true } m ? m.Groups["value"].Value : id.Literal.TrimEnd('L'),
        EnumValue e => e.Name,
        Value v => Display(v.Raw),
        DateTimeOffset d => d.ToString("yyyy-MM-dd HH:mm", CultureInfo.InvariantCulture),
        DateTime d => d.ToString("yyyy-MM-dd HH:mm", CultureInfo.InvariantCulture),
        IFormattable f => f.ToString(null, CultureInfo.InvariantCulture),
        _ => value.ToString(),
    };

    // ------------------------------------------------------------------ var olan dosyalar

    private static (int? Count, ulong? Seed, Dictionary<string, string> Kinds) ReadMarker(string file)
    {
        var kinds = new Dictionary<string, string>(StringComparer.Ordinal);
        if (!File.Exists(file))
            return (null, null, kinds);

        string? line = File.ReadLines(file).FirstOrDefault(l => l.StartsWith(Marker, StringComparison.Ordinal));
        if (line is null)
            return (null, null, kinds);

        Match match = MarkerLine().Match(line);
        if (!match.Success)
            return (null, null, kinds);
        foreach (string pair in SplitTopLevel(match.Groups["kinds"].Value, '|'))
        {
            int equals = pair.IndexOf('=', StringComparison.Ordinal);
            if (equals > 0)
                kinds[pair[..equals].Trim()] = pair[(equals + 1)..].Trim();
        }

        return (int.Parse(match.Groups["count"].Value, CultureInfo.InvariantCulture), ulong.Parse(match.Groups["seed"].Value, CultureInfo.InvariantCulture), kinds);
    }

    /// <summary>Başka entity'nin sahte verisindeki Id'lerin literal'leri (<c>Guid.Parse("...")</c>, <c>1000001</c>).</summary>
    private static List<string>? ReadIds(string file)
    {
        if (!File.Exists(file))
            return null;
        List<string> ids = IdLiteral().Matches(File.ReadAllText(file)).Select(m => m.Groups["id"].Value).ToList();
        return ids.Count == 0 ? null : ids;
    }

    private static string WithoutComments(string text) =>
        string.Join('\n', text.Split('\n').Where(l => !l.TrimStart().StartsWith("//", StringComparison.Ordinal)));

    private static int? MaxLengthValue(string entityText, string property)
    {
        Match match = Regex.Match(entityText, $@"const\s+int\s+{Regex.Escape(Names.Pascal(property))}MaxLength\s*=\s*(?<value>\d+)\s*;");
        return match.Success ? int.Parse(match.Groups["value"].Value, CultureInfo.InvariantCulture) : null;
    }

    /// <summary>Domain'deki enum'un ad alanı ve değerleri.</summary>
    private static (string Namespace, IReadOnlyList<string> Values)? EnumOf(SolutionLayout layout, string name)
    {
        foreach (string file in SolutionLayout.SourceFiles(layout.Domain))
        {
            string text = File.ReadAllText(file);
            if (!text.Contains("enum " + name, StringComparison.Ordinal))
                continue;
            EnumDeclarationSyntax? declaration = CSharpSyntaxTree.ParseText(text).GetCompilationUnitRoot()
                .DescendantNodes().OfType<EnumDeclarationSyntax>().FirstOrDefault(e => e.Identifier.Text == name);
            if (declaration is not null)
            {
                string ns = declaration.Ancestors().OfType<BaseNamespaceDeclarationSyntax>().FirstOrDefault()?.Name.ToString() ?? string.Empty;
                return (ns, declaration.Members.Select(m => m.Identifier.Text).ToList());
            }
        }

        return null;
    }

    private static IEnumerable<string> SplitTopLevel(string text, char separator)
    {
        int depth = 0, start = 0;
        bool quoted = false;
        for (int i = 0; i < text.Length; i++)
        {
            char c = text[i];
            if (c == '"')
                quoted = !quoted;
            else if (!quoted && c == '(')
                depth++;
            else if (!quoted && c == ')')
                depth--;
            else if (!quoted && depth == 0 && c == separator)
            {
                yield return text[start..i];
                start = i + 1;
            }
        }

        if (start < text.Length)
            yield return text[start..];
    }

    // ------------------------------------------------------------------ Configuration

    private static InjectResult AddHasData(string text, string entity)
    {
        string call = $"builder.HasData({entity}FakeData.Items);";
        if (text.Contains(call, StringComparison.Ordinal))
            return new InjectResult(text, null);

        Match table = ToTableLine().Match(text);
        if (!table.Success)
            return new InjectResult(text, $"'builder.ToTable(...)' satırı bulunamadı; Configure'a elle ekle: {call}");

        string indent = table.Groups["indent"].Value;
        int end = table.Index + table.Length;
        return new InjectResult(text[..end] + "\n" + indent + call + " // SAHTE veri (FakeData/" + entity + "FakeData.cs): yayından önce kaldır" + text[end..], null);
    }

    private static InjectResult RemoveHasData(string text, string entity)
    {
        string call = $"builder.HasData({entity}FakeData.Items);";
        string[] lines = text.Split('\n');
        if (!lines.Any(l => l.Contains(call, StringComparison.Ordinal)))
            return new InjectResult(text, null);
        return new InjectResult(string.Join('\n', lines.Where(l => !l.Contains(call, StringComparison.Ordinal))), null);
    }

    [GeneratedRegex(@"^// canfxgen:fake-data count=(?<count>\d+); seed=(?<seed>\d+); kinds=(?<kinds>.*)$")]
    private static partial Regex MarkerLine();

    [GeneratedRegex(@"new \{ Id = (?<id>Guid\.Parse\(""[0-9a-fA-F-]{36}""\)|\d+L?),")]
    private static partial Regex IdLiteral();

    [GeneratedRegex(@"HasIndex\(\s*\w+\s*=>\s*\w+\.(?<member>\w+)\s*(?:,[^)]*)?\)[^;]*?\.IsUnique\(")]
    private static partial Regex UniqueIndex();

    [GeneratedRegex(@"(?m)^(?<indent>[ \t]*)builder\.ToTable\([^\n]*;")]
    private static partial Regex ToTableLine();

    [GeneratedRegex(@"^[\w.]+\.Parse\(""(?<value>(?:[^""\\]|\\.)*)""")]
    private static partial Regex QuotedArgument();
}
