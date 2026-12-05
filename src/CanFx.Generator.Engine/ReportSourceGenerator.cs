using System.Globalization;
using System.Text;
using System.Text.RegularExpressions;
using CanFx.Reporting;

namespace CanFx.Generator.Engine;

/// <summary><c>canfxgen generate report-source</c> seçenekleri.</summary>
public sealed record ReportSourceGenerationOptions
{
    /// <summary>Kaynağın adı (raporlarda <c>dataSource</c>). Boşsa çoğulun camelCase'i: <c>Sale</c> → <c>sales</c>.</summary>
    public string? Name { get; init; }

    /// <summary>Kaynağın görünen adı. Boşsa çoğul ad (<c>Sales</c>).</summary>
    public string? Caption { get; init; }

    /// <summary>Rapora girecek özellikler (C# adlarıyla). Boşsa entity'nin bütün düz alanları.</summary>
    public IReadOnlyList<string>? Fields { get; init; }

    /// <summary>Özellik → görünen ad (<c>OrderNo=Sipariş no</c>).</summary>
    public IReadOnlyDictionary<string, string>? Captions { get; init; }

    /// <summary>Verilirse bu adla bir belge raporu (<c>Reports/{Ad}.cfxreport</c>) da oluşturulur.</summary>
    public string? Report { get; init; }

    /// <summary>
    /// Verilirse <see cref="Report"/> dosyasının içeriği bu JSON dosyasıdır (Rider'daki Report Wizard'ın ürettiği rapor);
    /// verilmezse hazır iskelet yazılır. İçerik yazılmadan önce rapor biçimine göre doğrulanır.
    /// </summary>
    public string? ReportFile { get; init; }

    public string? Plural { get; init; }

    /// <summary>
    /// İlişkili entity'lerden (EF Core modeli: <c>CategoryId</c> → <c>Category</c>) satıra eklenecek alanlar: <c>auto</c> (her
    /// ilişkinin görünen alanı), <c>Category</c> (görünen alanı) ya da <c>Category.Code</c> (belirli alan).
    /// </summary>
    public IReadOnlyList<string>? Relations { get; init; }

    /// <summary>
    /// Ana-detay: bu entity'nin bağlı olduğu ana entity (ör. <c>OrderLine</c> için <c>Order</c>). Ananın görünen alanı ve tarihi
    /// satıra eklenir; <see cref="Report"/> verilmişse rapor ana kayda göre gruplanır.
    /// </summary>
    public string? Master { get; init; }
}

/// <summary>Entity'nin bir ilişkisi: yabancı anahtar alanı ve hedef entity.</summary>
/// <param name="Navigation">İlişkinin adı (<c>CategoryId</c> → <c>Category</c>).</param>
/// <param name="Entity">Hedef entity.</param>
/// <param name="ForeignKey">Yabancı anahtar özelliği.</param>
/// <param name="DisplayField">Hedefin görünen alanı (ad, başlık, kod); yoksa boş.</param>
/// <param name="Fields">Hedefin rapora alınabilen alanları.</param>
/// <param name="Available">Hedefin DbSet'i var mı (yoksa alanları eklenemez).</param>
public sealed record ReportSourceRelation(string Navigation, string Entity, string ForeignKey, string? DisplayField, IReadOnlyList<string> Fields, bool Available);

/// <summary>Kaynağın bir alanı (IDE diyaloğu için).</summary>
/// <param name="Property">Entity'deki özelliğin adı.</param>
/// <param name="Type">C# tipi (<c>decimal</c>, <c>string?</c>).</param>
/// <param name="Field">Rapordaki adı (camelCase).</param>
/// <param name="Included">Satır tipinde olacak mı.</param>
/// <param name="Caption">Görünen ad.</param>
/// <param name="Format">Varsayılan biçim (<c>N2</c>).</param>
public sealed record ReportSourceField(string Property, string Type, string Field, bool Included, string? Caption, string? Format);

/// <summary>Entity'nin rapor kaynağı durumu: önerilen ad, alanlar, var olan satır tipi.</summary>
public sealed record ReportSourceDescription(
    string Entity,
    string Name,
    string Caption,
    string RowType,
    string RowFile,
    string? DbSet,
    bool Exists,
    string? DefaultReport,
    IReadOnlyList<ReportSourceField> Fields,
    IReadOnlyList<string> Warnings)
{
    /// <summary>Entity'nin ilişkileri (yabancı anahtarlarından).</summary>
    public IReadOnlyList<ReportSourceRelation> Relations { get; init; } = [];

    /// <summary>Bu entity'ye bağlı detay entity'leri (ana-detay raporu onlardan üretilir: <c>--master</c>).</summary>
    public IReadOnlyList<string> Details { get; init; } = [];

    /// <summary>Ana-detay raporunun gruplandığı alan (rapordaki adıyla); ana verilmemişse boş.</summary>
    public string? GroupField { get; init; }
}

/// <summary>
/// Entity'den rapor veri kaynağı üretir:
/// <code>
/// Persistence/Reports/{Entity}ReportRow.cs     [ReportSource("sales")] record: rapora girecek alanlar (başlık, biçim, gizli)
/// PersistenceServiceRegistration.cs            reporting.AddSource("sales", sp => db.Sales.AsNoTracking().Select(...))
/// Persistence/Reports/{Rapor}.cfxreport        (isteğe bağlı) bu kaynaktan rapor iskeleti
/// </code>
/// Kaynak <c>// canfxgen:report-sources</c> işaretinin üstüne eklenir; işaret yoksa (eski projeler) raporlama kurulumunun
/// (<c>AddGoogleFonts</c> ya da <c>CanReportingBuilder reporting = ...;</c>) hemen altına, işaretiyle birlikte.
/// Rapordaki alan adları, başlıklar ve gizlilik çalışma zamanında satır tipinin <c>[ReportField]</c> işaretlerinden okunur.
/// </summary>
public static partial class ReportSourceGenerator
{
    public const string Marker = "canfxgen:report-sources";

    private static readonly HashSet<string> NumberTypes = new(StringComparer.Ordinal)
    {
        "byte", "sbyte", "short", "ushort", "int", "uint", "long", "ulong", "float", "double", "decimal",
    };

    /// <summary>Rapor kaynağının mevcut / önerilen hali (Rider diyaloğu).</summary>
    public static ReportSourceDescription Describe(SolutionLayout layout, EntityModel entity, ReportSourceGenerationOptions? options = null)
    {
        ArgumentNullException.ThrowIfNull(layout);
        ArgumentNullException.ThrowIfNull(entity);
        options ??= new ReportSourceGenerationOptions();

        var warnings = new List<string>();
        Source source = Resolve(layout, entity, options, warnings);
        return new ReportSourceDescription(
            entity.Name,
            source.Name,
            source.Caption,
            source.RowType,
            source.RowFile,
            source.DbSet?.Property,
            File.Exists(source.RowFile),
            source.Plural,
            source.Fields.Select(f => new ReportSourceField(f.Property, f.Type, Names.Camel(f.Property), f.Included, f.Caption, f.Format)).ToList(),
            warnings)
        {
            Relations = source.Relations.Select(r => new ReportSourceRelation(
                r.Navigation,
                r.Target.Name,
                r.ForeignKey,
                DisplayProperty(r.Target)?.Name,
                r.Target.ScalarProperties.Where(p => p.Kind == PropertyKind.Scalar && p.Name is not ("Id" or "TenantId")).Select(p => p.Name).ToList(),
                r.DbSet is not null)).ToList(),
            Details = FindDetails(layout, entity),
            GroupField = source.GroupProperty is null ? null : Names.Camel(source.GroupProperty),
        };
    }

    /// <summary>Satır tipi, kaynak kaydı ve (istenirse) rapor dosyası.</summary>
    /// <exception cref="GeneratorException">Raporlama kapalı, entity'nin DbSet'i yok ya da kaynak adı başka tipte kullanılmış.</exception>
    public static GenerationPlan Plan(SolutionLayout layout, EntityModel entity, ReportSourceGenerationOptions? options = null)
    {
        ArgumentNullException.ThrowIfNull(layout);
        ArgumentNullException.ThrowIfNull(entity);
        options ??= new ReportSourceGenerationOptions();

        var warnings = new List<string>();
        Source source = Resolve(layout, entity, options, warnings);
        if (source.DbSet is null)
        {
            throw new GeneratorException(
                $"{entity.Name} için DbSet bulunamadı (Persistence'ta DbSet<{entity.Name}>). Önce CRUD üret: canfxgen generate crud {entity.Name}");
        }

        string registration = RegistrationFile(layout);
        string registrationText = File.ReadAllText(registration);
        if (!IsReportingEnabled(layout, registrationText))
        {
            throw new GeneratorException(
                "Projede raporlama açık değil (canfx.json → Reporting). Önce aç: canfxgen add Reporting");
        }

        List<Field> included = source.Fields.Where(f => f.Included).ToList();
        if (included.Count == 0)
            throw new GeneratorException("Rapora en az bir alan girmeli.");

        var plan = new GenerationPlan();
        plan.AddFile(source.RowFile, RowType(layout, entity, source, included));

        string block = SourceRegistration(source, included);
        string[] usings =
        [
            $"{layout.RootNamespace}.Persistence.Reports",
            source.DbSet.Namespace,
            "Microsoft.EntityFrameworkCore",
        ];
        if (registrationText.Contains("// " + Marker, StringComparison.Ordinal))
            plan.Inject(registration, Marker, block, usings);
        else
            plan.Edit(registration, $"rapor kaynağı: {source.Name}", text => InjectWithoutMarker(text, block, usings));

        if (options.Report is { Length: > 0 } report)
        {
            var model = new ReportSourceModel(
                source.Name,
                source.Caption,
                source.RowType,
                source.RowFile,
                included.Where(f => !f.Hidden).Select(f => new ReportFieldModel(Names.Camel(f.Property), f.Property, DataType(f.BareType), f.BareType, f.Caption, f.Format, null)).ToList());
            // İlişki alanı ya da ana-detay varsa rapor iskelet yerine otomatik düzenle kurulur (ana kayda göre gruplu).
            string? content = null;
            if (options.ReportFile is { Length: > 0 } reportFile)
            {
                content = File.Exists(reportFile) ? File.ReadAllText(reportFile) : throw new GeneratorException($"Rapor dosyası bulunamadı: {reportFile}");
            }
            else if (source.GroupProperty is not null || included.Any(f => f.Expression is not null))
            {
                var auto = new ReportAutoOptions { Groups = source.GroupProperty is null ? [] : [Names.Camel(source.GroupProperty)] };
                content = CanFx.Reporting.Documents.ReportDocumentJson.Serialize(ReportAutoLayout.Build(report, model, auto));
            }
            plan.Include(ReportDesigner.PlanNewReport(layout.Root, report, model, Path.GetDirectoryName(source.RowFile), content));
        }

        return plan;
    }

    /// <summary>Projede raporlama açık mı: canfx.json → Reporting ya da kurulum kodu.</summary>
    public static bool IsReportingEnabled(SolutionLayout layout)
    {
        ArgumentNullException.ThrowIfNull(layout);
        string registration = RegistrationFile(layout);
        return IsReportingEnabled(layout, File.Exists(registration) ? File.ReadAllText(registration) : string.Empty);
    }

    private static bool IsReportingEnabled(SolutionLayout layout, string registrationText)
    {
        Dictionary<string, string> options = FeaturePatcher.ReadOptions(layout, []);
        if (options.TryGetValue("Reporting", out string? value))
            return value == "true";
        return registrationText.Contains("AddCanReporting(", StringComparison.Ordinal);
    }

    // ================================================================ model

    private sealed record DbSetInfo(string Property, string Context, string Namespace);

    private sealed record Field(string Property, string Type, bool Included, bool Hidden, string? Caption, string? Format, string? Expression = null)
    {
        public string BareType => Type.TrimEnd('?');
    }

    private sealed record Source(string Name, string Caption, string Plural, string RowType, string RowFile, DbSetInfo? DbSet, List<Field> Fields)
    {
        public List<Relation> Relations { get; init; } = [];

        public string? GroupProperty { get; init; }
    }

    /// <summary>Yabancı anahtardan bulunan ilişki: <c>CategoryId</c> → <c>Category</c> entity'si ve DbSet'i.</summary>
    private sealed record Relation(string Navigation, string ForeignKey, EntityModel Target, DbSetInfo? DbSet);

    private static readonly string[] DisplayHints = ["Name", "Title", "FullName", "Code", "Number", "No"];

    /// <summary>Entity'yi listede temsil eden metin alanı: ad, başlık, kod; yoksa ilk metin alanı.</summary>
    private static EntityProperty? DisplayProperty(EntityModel entity)
    {
        List<EntityProperty> texts = entity.ScalarProperties.Where(p => p.Kind == PropertyKind.Scalar && p.IsString).ToList();
        return DisplayHints.Select(hint => texts.FirstOrDefault(p => p.Name == hint)).FirstOrDefault(p => p is not null)
            ?? texts.FirstOrDefault(p => DisplayHints.Any(hint => p.Name.EndsWith(hint, StringComparison.Ordinal)))
            ?? texts.FirstOrDefault();
    }

    /// <summary>
    /// EF Core modelindeki ilişkiler, koddan: <c>XxxId</c> adlı her alan için <c>Xxx</c> entity'si (ya da adın sonu:
    /// <c>ParentCategoryId</c> → <c>Category</c>).
    /// </summary>
    private static List<Relation> FindRelations(SolutionLayout layout, EntityModel entity)
    {
        var relations = new List<Relation>();
        List<string> names = EntityReader.List(layout).Select(e => e.Name).Distinct(StringComparer.Ordinal).ToList();
        foreach (EntityProperty property in entity.ScalarProperties)
        {
            if (property.Name.Length <= 2 || !property.Name.EndsWith("Id", StringComparison.Ordinal) || property.Name == "TenantId")
                continue;
            string navigation = property.Name[..^2];
            string? target = names.Contains(navigation, StringComparer.Ordinal)
                ? navigation
                : names.Where(n => navigation.EndsWith(n, StringComparison.Ordinal)).OrderByDescending(n => n.Length).FirstOrDefault();
            if (target is null)
                continue;
            try
            {
                relations.Add(new Relation(navigation, property.Name, EntityReader.Read(layout, target), FindDbSet(layout, target)));
            }
            catch (GeneratorException)
            {
                // Okunamayan hedef (aynı adlı iki entity vb.): ilişki atlanır.
            }
        }

        return relations;
    }

    /// <summary>Bu entity'yi yabancı anahtarla gösteren entity'ler (<c>Order</c> için <c>OrderId</c> alanı olanlar).</summary>
    private static List<string> FindDetails(SolutionLayout layout, EntityModel entity)
    {
        var details = new List<string>();
        foreach (string name in EntityReader.List(layout).Select(e => e.Name).Distinct(StringComparer.Ordinal))
        {
            if (name == entity.Name)
                continue;
            try
            {
                if (EntityReader.Read(layout, name).ScalarProperties.Any(p => p.Name == entity.Name + "Id"))
                    details.Add(name);
            }
            catch (GeneratorException)
            {
                // Okunamayan entity atlanır.
            }
        }

        return details;
    }

    /// <summary>İlişkili entity'nin bir alanı: satırda <c>CategoryName</c>, sorguda ilişkili tablodan alt sorgu (SQL'e çevrilir).</summary>
    private static Field RelationField(Relation relation, EntityProperty property, List<Field> existing, string? caption)
    {
        string name = property.Name.StartsWith(relation.Navigation, StringComparison.Ordinal) ? property.Name : relation.Navigation + property.Name;
        if (existing.Any(f => f.Property == name))
            name = relation.Navigation + property.Name;
        while (existing.Any(f => f.Property == name))
            name += "2";
        string value = property.IsString || property.IsNullable ? "r." + property.Name : $"({property.BareType}?)r.{property.Name}";
        string expression = $"db.{relation.DbSet!.Property}.Where(r => r.Id == e.{relation.ForeignKey}).Select(r => {value}).FirstOrDefault()";
        return new Field(name, property.BareType + "?", Included: true, Hidden: false, caption, FormatOf(property.BareType), expression);
    }

    private static Source Resolve(SolutionLayout layout, EntityModel entity, ReportSourceGenerationOptions options, List<string> warnings)
    {
        DbSetInfo? dbSet = FindDbSet(layout, entity.Name);
        if (dbSet is null)
            warnings.Add($"DbSet<{entity.Name}> bulunamadı: önce CRUD üret (canfxgen generate crud {entity.Name}).");

        string plural = options.Plural ?? dbSet?.Property ?? Names.Plural(entity.Name);
        string name = string.IsNullOrWhiteSpace(options.Name) ? Names.Camel(plural) : options.Name.Trim();
        if (!SourceName().IsMatch(name))
            throw new GeneratorException($"Geçersiz kaynak adı: '{name}' (harf, rakam, '-' ve '_'; harfle başlar).");
        string caption = string.IsNullOrWhiteSpace(options.Caption) ? Names.Words(plural) : options.Caption.Trim();
        string rowType = entity.Name + "ReportRow";
        string rowFile = Path.Combine(layout.Persistence, "Reports", rowType + ".cs");

        // Aynı ad başka bir satır tipinde: raporlar karışır.
        ReportSourceModel? existing = ReportDesigner.ReadSources(layout.Root).FirstOrDefault(s => string.Equals(s.Name, name, StringComparison.OrdinalIgnoreCase));
        if (existing is not null && existing.TypeName != rowType)
            throw new GeneratorException($"'{name}' kaynak adı {existing.TypeName} tipinde kullanılıyor ({existing.FilePath}). Başka bir ad ver: --name");

        HashSet<string>? chosen = options.Fields is { Count: > 0 } list ? new HashSet<string>(list.Select(f => f.Trim()), StringComparer.OrdinalIgnoreCase) : null;
        string? Caption(string property) => options.Captions?.FirstOrDefault(c => string.Equals(c.Key, property, StringComparison.OrdinalIgnoreCase)).Value is { Length: > 0 } text ? text : null;
        bool Included(string property) => chosen is null || chosen.Contains(property);

        var fields = new List<Field> { new("Id", entity.IdType, true, Hidden: true, null, null) };
        foreach (EntityProperty property in entity.ScalarProperties)
        {
            if (property.Name is "Id" or "TenantId")
                continue;
            fields.Add(new Field(property.Name, property.Type, Included(property.Name), Hidden: false, Caption(property.Name), FormatOf(property.BareType)));
        }

        // Kayıt tarihi (Audited taban sınıflar): raporlarda sık gerekir; listeden çıkarılabilir.
        if (entity.IsAudited)
            fields.Add(new Field("CreatedAt", "DateTimeOffset", chosen is null ? true : chosen.Contains("CreatedAt"), Hidden: false, Caption("CreatedAt"), null));

        // İlişkili entity'lerin alanları (--relations) ve ana-detay (--master).
        List<Relation> relations = FindRelations(layout, entity);
        var requested = new List<(Relation Relation, EntityProperty Property)>();
        void Request(Relation relation, EntityProperty? property)
        {
            if (property is null || property.Kind != PropertyKind.Scalar)
                return;
            if (relation.DbSet is null)
            {
                warnings.Add($"DbSet<{relation.Target.Name}> bulunamadı: {relation.Navigation} ilişkisinin alanları eklenemedi.");
                return;
            }

            if (!requested.Any(r => ReferenceEquals(r.Relation, relation) && r.Property.Name == property.Name))
                requested.Add((relation, property));
        }

        Relation? Find(string text) => relations.FirstOrDefault(r => string.Equals(r.Navigation, text, StringComparison.OrdinalIgnoreCase))
            ?? relations.FirstOrDefault(r => string.Equals(r.Target.Name, text, StringComparison.OrdinalIgnoreCase));

        foreach (string entry in options.Relations ?? [])
        {
            string text = entry.Trim();
            if (text.Length == 0 || text.Equals("none", StringComparison.OrdinalIgnoreCase))
                continue;
            if (text.Equals("auto", StringComparison.OrdinalIgnoreCase))
            {
                foreach (Relation each in relations)
                    Request(each, DisplayProperty(each.Target));
                continue;
            }

            string[] parts = text.Split('.', 2);
            if (Find(parts[0]) is not { } relation)
            {
                warnings.Add($"'{parts[0]}' {entity.Name}'in bir ilişkisi değil (atlandı). İlişkiler: {(relations.Count == 0 ? "yok" : string.Join(", ", relations.Select(r => r.Navigation)))}.");
                continue;
            }

            EntityProperty? property = parts.Length == 1
                ? DisplayProperty(relation.Target)
                : relation.Target.ScalarProperties.FirstOrDefault(p => string.Equals(p.Name, parts[1], StringComparison.OrdinalIgnoreCase));
            if (property is null)
                warnings.Add($"{relation.Target.Name} içinde '{(parts.Length == 1 ? "görünen alan" : parts[1])}' bulunamadı (atlandı).");
            else
                Request(relation, property);
        }

        Relation? parent = null;
        EntityProperty? parentDisplay = null;
        if (options.Master is { Length: > 0 } master)
        {
            parent = Find(master.Trim())
                ?? throw new GeneratorException($"{entity.Name} içinde {master} ilişkisi bulunamadı: {master}Id alanı ve {master} entity'si gerekir.");
            parentDisplay = DisplayProperty(parent.Target);
            Request(parent, parentDisplay);
            Request(parent, parent.Target.ScalarProperties.FirstOrDefault(p => p.BareType is "DateTime" or "DateTimeOffset" or "DateOnly"));
        }

        string? groupProperty = null;
        foreach ((Relation relation, EntityProperty property) in requested)
        {
            Field field = RelationField(relation, property, fields, null);
            fields.Add(field);
            if (parent is not null && ReferenceEquals(relation, parent) && parentDisplay is not null && property.Name == parentDisplay.Name)
                groupProperty = field.Property;
        }

        if (chosen is not null)
        {
            foreach (string unknown in chosen.Where(c => !fields.Any(f => string.Equals(f.Property, c, StringComparison.OrdinalIgnoreCase))))
                warnings.Add($"'{unknown}' {entity.Name}'in rapora girebilen bir alanı değil (atlandı).");
        }

        return new Source(name, caption, plural, rowType, rowFile, dbSet, fields) { Relations = relations, GroupProperty = groupProperty };
    }

    private static string? FormatOf(string type) => type is "decimal" or "double" or "float" ? "N2" : null;

    private static ReportDataType DataType(string type) => type switch
    {
        "bool" => ReportDataType.Boolean,
        "DateTime" or "DateTimeOffset" or "DateOnly" => ReportDataType.Date,
        _ when NumberTypes.Contains(type) => ReportDataType.Number,
        _ => ReportDataType.String,
    };

    /// <summary>Persistence'ta <c>DbSet&lt;Entity&gt; Ad</c>: özelliğin adı, DbContext'in adı ve ad alanı.</summary>
    private static DbSetInfo? FindDbSet(SolutionLayout layout, string entity)
    {
        var pattern = new Regex($@"\bDbSet<\s*(?:[\w.]+\.)?{Regex.Escape(entity)}\s*>\s+(\w+)", RegexOptions.CultureInvariant);
        foreach (string file in SolutionLayout.SourceFiles(layout.Persistence))
        {
            string text = File.ReadAllText(file);
            if (pattern.Match(text) is not { Success: true } match)
                continue;
            string context = ClassName().Matches(text[..match.Index]).LastOrDefault()?.Groups[1].Value ?? "BaseDbContext";
            string ns = NamespaceName().Match(text) is { Success: true } n ? n.Groups[1].Value : $"{layout.RootNamespace}.Persistence.Contexts";
            return new DbSetInfo(match.Groups[1].Value, context, ns);
        }

        return null;
    }

    private static string RegistrationFile(SolutionLayout layout) => Path.Combine(layout.Persistence, "PersistenceServiceRegistration.cs");

    // ================================================================ kod

    private static string RowType(SolutionLayout layout, EntityModel entity, Source source, List<Field> fields)
    {
        var usings = new SortedSet<string>(StringComparer.Ordinal) { "CanFx.Reporting" };
        if (entity.Properties.Any(p => p.Kind == PropertyKind.Enum && fields.Any(f => f.Property == p.Name)))
            usings.Add(entity.Namespace); // enum çoğunlukla entity'nin yanında

        var code = new StringBuilder();
        code.AppendLine("// canfxgen ile üretildi; artık senin kodun, istediğin gibi değiştir.");
        foreach (string @using in usings)
            code.AppendLine(CultureInfo.InvariantCulture, $"using {@using};");
        code.AppendLine();
        code.AppendLine(CultureInfo.InvariantCulture, $"namespace {layout.RootNamespace}.Persistence.Reports;");
        code.AppendLine();
        code.AppendLine("/// <summary>");
        code.AppendLine(CultureInfo.InvariantCulture, $"/// \"{source.Name}\" rapor kaynağının bir satırı ({entity.Name}). Kaynak PersistenceServiceRegistration'da");
        code.AppendLine("/// (<c>AddSource</c>): alan ekler ya da çıkarırsan oradaki <c>Select</c>'i de aynı sırayla güncelle.");
        code.AppendLine("/// Başlık, biçim ve gizlilik <c>[property: ReportField(...)]</c> ile; Rider'daki tasarımcı alanları buradan okur.");
        code.AppendLine("/// </summary>");
        code.AppendLine(CultureInfo.InvariantCulture, $"[ReportSource(\"{source.Name}\", Caption = \"{Escape(source.Caption)}\")]");
        // Özellikler atamayla doldurulur (new Row { A = e.A }): EF Core, kurucuyla kurulan satırın üzerindeki süzgeci
        // (rapor filtresi, parametre) SQL'e çeviremez; atamalı biçimde çevirir.
        code.AppendLine(CultureInfo.InvariantCulture, $"public sealed record {source.RowType}");
        code.AppendLine("{");
        for (int i = 0; i < fields.Count; i++)
        {
            Field field = fields[i];
            var arguments = new List<string>();
            if (field.Hidden)
                arguments.Add("Hidden = true");
            if (field.Caption is not null)
                arguments.Add($"Caption = \"{Escape(field.Caption)}\"");
            if (field.Format is not null)
                arguments.Add($"Format = \"{field.Format}\"");
            if (i > 0)
                code.AppendLine();
            if (arguments.Count > 0)
                code.AppendLine(CultureInfo.InvariantCulture, $"    [ReportField({string.Join(", ", arguments)})]");
            string initial = field.Type is "string" or "String" ? " = string.Empty;" : string.Empty;
            code.AppendLine(CultureInfo.InvariantCulture, $"    public {field.Type} {field.Property} {{ get; init; }}{initial}");
        }

        code.AppendLine("}");

        // TODO notu: hesaplanmış alanlar (ör. tutar) için
        code.AppendLine();
        code.AppendLine("// TODO(canfxgen): Hesaplanan alan gerekiyorsa (ör. Amount = Quantity * UnitPrice) record'a ekle ve AddSource'taki");
        code.AppendLine("// Select'te hesapla: veritabanı modunda SQL'e çevrilir.");
        return code.ToString();
    }

    private static string SourceRegistration(Source source, List<Field> fields)
    {
        string arguments = string.Join(", ", fields.Select(f => $"{f.Property} = {f.Expression ?? "e." + f.Property}"));
        if (fields.Any(f => f.Expression is not null))
        {
            // İlişkili tablolardan alan var: alt sorgular aynı DbContext üzerinden yazılır.
            return $$"""
                reporting.AddSource("{{source.Name}}", sp =>
                {
                    {{source.DbSet!.Context}} db = sp.GetRequiredService<{{source.DbSet.Context}}>();
                    return db.{{source.DbSet.Property}}.AsNoTracking()
                        .Select(e => new {{source.RowType}} { {{arguments}} });
                });
                """;
        }

        return $$"""
            reporting.AddSource("{{source.Name}}", sp => sp.GetRequiredService<{{source.DbSet!.Context}}>().{{source.DbSet.Property}}.AsNoTracking()
                .Select(e => new {{source.RowType}} { {{arguments}} }));
            """;
    }

    /// <summary>İşaretsiz (eski) projede: raporlama kurulumunun altına işaretiyle birlikte ekler.</summary>
    private static InjectResult InjectWithoutMarker(string text, string block, IReadOnlyList<string> usings)
    {
        string newline = text.Contains("\r\n", StringComparison.Ordinal) ? "\r\n" : "\n";
        List<string> lines = text.Split('\n').Select(l => l.TrimEnd('\r')).ToList();

        // Eklenecek yer: AddGoogleFonts bloğunun sonu, yoksa "CanReportingBuilder reporting = ...;" ifadesinin sonu.
        // Girinti, o ifadenin başladığı satırınki.
        int start = lines.FindIndex(l => l.Contains("reporting.AddGoogleFonts(", StringComparison.Ordinal));
        int end = start < 0 ? -1 : lines.FindIndex(start, l => l.Trim() == "});");
        if (end < 0)
        {
            start = lines.FindIndex(l => l.Contains("CanReportingBuilder reporting", StringComparison.Ordinal));
            end = start < 0 ? -1 : lines.FindIndex(start, l => l.TrimEnd().EndsWith(';'));
        }

        if (end < 0)
        {
            return new InjectResult(text,
                $"Raporlama kurulumu (CanReportingBuilder reporting = services.AddCanReporting()...) bulunamadı; kaynağı elle ekle: {block.Split('\n')[0].Trim()}");
        }

        string indent = lines[start][..(lines[start].Length - lines[start].TrimStart().Length)];
        lines.InsertRange(end + 1, [string.Empty, indent + "// Rapor veri kaynakları (canfxgen generate report-source her kaynak için bir kayıt ekler).", indent + "// " + Marker]);
        return SourceEditor.Inject(string.Join(newline, lines), Marker, block, usings);
    }

    private static string Escape(string text) => text.Replace("\\", "\\\\", StringComparison.Ordinal).Replace("\"", "\\\"", StringComparison.Ordinal);

    [GeneratedRegex(@"^[A-Za-z][A-Za-z0-9_-]*$")]
    private static partial Regex SourceName();

    [GeneratedRegex(@"\bclass\s+(\w+)")]
    private static partial Regex ClassName();

    [GeneratedRegex(@"^\s*namespace\s+([\w.]+)", RegexOptions.Multiline)]
    private static partial Regex NamespaceName();
}
