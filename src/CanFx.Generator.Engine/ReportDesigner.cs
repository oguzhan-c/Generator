// ReportDesigner.cs: canfxgen report komutlarının motoru: [ReportSource] tiplerini okur, rapor iskeleti, denetim ve sahte veriyle önizleme.
using System.Globalization;
using System.Text.Json;
using CanFx.FakeData;
using CanFx.Reporting;
using CanFx.Reporting.Documents;
using PageOrientation = CanFx.Reporting.Documents.PageOrientation;
using Microsoft.CodeAnalysis;
using Microsoft.CodeAnalysis.CSharp;
using Microsoft.CodeAnalysis.CSharp.Syntax;

namespace CanFx.Generator.Engine;

/// <summary>Rapor veri kaynağı: <c>[ReportSource("ad")]</c> ile işaretli satır tipi.</summary>
/// <param name="Name">Kaynağın adı (raporlarda <c>dataSource</c>).</param>
/// <param name="Caption">Görünen ad.</param>
/// <param name="TypeName">Satır tipinin adı.</param>
/// <param name="FilePath">Tipin dosyası.</param>
/// <param name="Fields">Alanlar (gizliler hariç).</param>
public sealed record ReportSourceModel(string Name, string? Caption, string TypeName, string FilePath, IReadOnlyList<ReportFieldModel> Fields);

/// <summary>Kaynağın alanı.</summary>
/// <param name="Name">Rapordaki adı (camelCase: <c>UnitPrice</c> → <c>unitPrice</c>).</param>
/// <param name="Property">C# özelliğinin adı.</param>
/// <param name="Type">Rapor tipi: number, date, boolean, string.</param>
/// <param name="ClrType">C# tipi (soru işaretsiz: <c>decimal</c>, <c>DateTime</c>, <c>OrderStatus</c>).</param>
/// <param name="Caption">Görünen ad.</param>
/// <param name="Format">Varsayılan biçim.</param>
/// <param name="EnumValues">Enum ise değerleri (sahte veri için).</param>
public sealed record ReportFieldModel(string Name, string Property, ReportDataType Type, string ClrType, string? Caption, string? Format, IReadOnlyList<string>? EnumValues);

/// <summary>Çözümdeki bir rapor dosyası.</summary>
public sealed record ReportFileModel(string Name, string Path, string? Title, string? DataSource);

/// <summary>Önizleme sonucu.</summary>
public sealed record ReportPreview(string Path, int Pages, int Rows, IReadOnlyList<string> Warnings);

/// <summary>
/// Rider tasarımcısının arka ucu. Kaynaklar sözdizimi ağacından okunur (derleme yapılmaz): çözüm derlenmese de alan
/// listesi gelir. Denetim ve önizleme CanFx.Reporting.Documents'ın kendisiyle yapılır (çalışma zamanıyla aynı motor).
/// </summary>
public static class ReportDesigner
{
    private static readonly string[] IgnoredDirectories = ["bin", "obj", ".git", ".idea", ".vs", "node_modules", "artifacts"];

    private static readonly HashSet<string> NumberTypes = new(StringComparer.Ordinal)
    {
        "byte", "sbyte", "short", "ushort", "int", "uint", "long", "ulong", "float", "double", "decimal",
        "Byte", "SByte", "Int16", "UInt16", "Int32", "UInt32", "Int64", "UInt64", "Single", "Double", "Decimal",
    };

    // Önizlemede az sayıda farklı değer alsın (gruplar anlamlı görünsün) diye bakılan ad parçaları.
    private static readonly string[] CategoryHints = ["category", "type", "status", "group", "segment", "region", "country", "city", "brand", "department"];

    /// <summary>Çözümün kökü: yukarı doğru ilk .slnx/.sln klasörü; yoksa başlangıç klasörü.</summary>
    public static string FindRoot(string start)
    {
        string full = Path.GetFullPath(start);
        string? directory = File.Exists(full) ? Path.GetDirectoryName(full) : full;
        for (string? current = directory; current is not null; current = Path.GetDirectoryName(current))
        {
            if (Directory.EnumerateFiles(current, "*.slnx").Any() || Directory.EnumerateFiles(current, "*.sln").Any())
                return current;
        }

        return directory ?? full;
    }

    // ================================================================ kaynaklar

    /// <summary>Çözümdeki <c>[ReportSource]</c> tipleri (ada göre).</summary>
    /// <exception cref="GeneratorException">Aynı ad iki tipte kullanılmış.</exception>
    public static IReadOnlyList<ReportSourceModel> ReadSources(string root)
    {
        var files = Files(root, "*.cs")
            .Select(path => (Path: path, Text: File.ReadAllText(path)))
            .ToList();
        var enums = files
            .Where(f => f.Text.Contains("enum ", StringComparison.Ordinal))
            .SelectMany(f => CSharpSyntaxTree.ParseText(f.Text).GetCompilationUnitRoot().DescendantNodes().OfType<EnumDeclarationSyntax>())
            .GroupBy(e => e.Identifier.Text, StringComparer.Ordinal)
            .ToDictionary(g => g.Key, g => (IReadOnlyList<string>)g.First().Members.Select(m => m.Identifier.Text).ToList(), StringComparer.Ordinal);

        var sources = new List<ReportSourceModel>();
        foreach ((string path, string text) in files.Where(f => f.Text.Contains("ReportSource", StringComparison.Ordinal)))
        {
            foreach (TypeDeclarationSyntax type in CSharpSyntaxTree.ParseText(text).GetCompilationUnitRoot().DescendantNodes().OfType<TypeDeclarationSyntax>())
            {
                if (Attribute(type.AttributeLists, "ReportSource") is not { } mark || Positional(mark) is not { Length: > 0 } name)
                    continue;
                sources.Add(new ReportSourceModel(name, Named(mark, "Caption"), type.Identifier.Text, path, Fields(type, enums)));
            }
        }

        if (sources.GroupBy(s => s.Name, StringComparer.OrdinalIgnoreCase).FirstOrDefault(g => g.Count() > 1) is { } duplicate)
            throw new GeneratorException($"'{duplicate.Key}' veri kaynağı adı birden fazla tipte: {string.Join(", ", duplicate.Select(s => s.TypeName))}.");
        return sources.OrderBy(s => s.Name, StringComparer.OrdinalIgnoreCase).ToList();
    }

    /// <summary>Alanlar: record'un birincil yapıcısındaki parametreler, sonra herkese açık özellikler (gizliler hariç).</summary>
    private static List<ReportFieldModel> Fields(TypeDeclarationSyntax type, IReadOnlyDictionary<string, IReadOnlyList<string>> enums)
    {
        var fields = new List<ReportFieldModel>();
        if (type is RecordDeclarationSyntax { ParameterList: { } parameters })
        {
            foreach (ParameterSyntax parameter in parameters.Parameters)
            {
                if (parameter.Type is null)
                    continue;
                // Birincil yapıcıda özelliğe ait işaret: [property: ReportField(...)]
                var lists = parameter.AttributeLists.Where(l => l.Target is null || l.Target.Identifier.Text == "property");
                Add(parameter.Identifier.Text, parameter.Type, Attribute(lists, "ReportField"));
            }
        }

        foreach (PropertyDeclarationSyntax property in type.Members.OfType<PropertyDeclarationSyntax>())
        {
            if (!property.Modifiers.Any(SyntaxKind.PublicKeyword) || property.Modifiers.Any(SyntaxKind.StaticKeyword))
                continue;
            bool readable = property.ExpressionBody is not null || property.AccessorList?.Accessors.Any(a => a.IsKind(SyntaxKind.GetAccessorDeclaration)) == true;
            if (readable)
                Add(property.Identifier.Text, property.Type, Attribute(property.AttributeLists, "ReportField"));
        }

        return fields;

        void Add(string property, TypeSyntax typeSyntax, AttributeSyntax? mark)
        {
            if (mark is not null && Named(mark, "Hidden") == "true")
                return;
            string clr = BareType(typeSyntax);
            enums.TryGetValue(clr, out IReadOnlyList<string>? values);
            fields.Add(new ReportFieldModel(CamelCase(property), property, TypeOf(clr), clr, mark is null ? null : Named(mark, "Caption"), mark is null ? null : Named(mark, "Format"), values));
        }
    }

    private static AttributeSyntax? Attribute(IEnumerable<AttributeListSyntax> lists, string name) =>
        lists.SelectMany(l => l.Attributes).FirstOrDefault(a =>
        {
            string simple = a.Name.ToString().Split('.')[^1];
            return simple == name || simple == name + "Attribute";
        });

    private static string? Positional(AttributeSyntax attribute) =>
        attribute.ArgumentList?.Arguments.FirstOrDefault(a => a.NameEquals is null && a.NameColon is null)?.Expression is LiteralExpressionSyntax literal
            ? literal.Token.ValueText
            : null;

    private static string? Named(AttributeSyntax attribute, string name) =>
        attribute.ArgumentList?.Arguments.FirstOrDefault(a => a.NameEquals?.Name.Identifier.Text == name)?.Expression switch
        {
            LiteralExpressionSyntax literal when literal.IsKind(SyntaxKind.StringLiteralExpression) => literal.Token.ValueText,
            LiteralExpressionSyntax literal => literal.Token.Text, // true / false / sayı
            _ => null,
        };

    private static string BareType(TypeSyntax type)
    {
        while (true)
        {
            switch (type)
            {
                case NullableTypeSyntax nullable:
                    type = nullable.ElementType;
                    continue;
                case GenericNameSyntax { Identifier.Text: "Nullable", TypeArgumentList.Arguments.Count: 1 } generic:
                    type = generic.TypeArgumentList.Arguments[0];
                    continue;
                case QualifiedNameSyntax qualified:
                    type = qualified.Right;
                    continue;
                case AliasQualifiedNameSyntax alias:
                    type = alias.Name;
                    continue;
            }

            return type.ToString();
        }
    }

    /// <summary>C# tipi → rapor tipi (<c>ReportField.TypeOf</c> ile aynı kural).</summary>
    private static ReportDataType TypeOf(string clr) => clr switch
    {
        "bool" or "Boolean" => ReportDataType.Boolean,
        "DateTime" or "DateTimeOffset" or "DateOnly" => ReportDataType.Date,
        _ when NumberTypes.Contains(clr) => ReportDataType.Number,
        _ => ReportDataType.String,
    };

    private static string CamelCase(string name) => name.Length == 0 || char.IsLower(name[0]) ? name : char.ToLowerInvariant(name[0]) + name[1..];

    /// <summary>Kaynağın alanları motorun tipleriyle.</summary>
    public static IReadOnlyList<ReportField> ToFields(ReportSourceModel source) =>
        source.Fields.Select(f => new ReportField(f.Name, f.Type) { Caption = f.Caption, Format = f.Format }).ToList();

    // ================================================================ rapor dosyaları

    /// <summary>Çözümdeki <c>.cfxreport</c> dosyaları (okunamayanlar adıyla yine listelenir).</summary>
    public static IReadOnlyList<ReportFileModel> ListReports(string root) =>
        Files(root, "*" + ReportDocumentJson.Extension)
            .Select(path =>
            {
                try
                {
                    ReportDocument document = ReportDocumentJson.Deserialize(File.ReadAllText(path));
                    return new ReportFileModel(NameOf(document, path), path, document.Title, document.DataSource);
                }
                catch (ReportDefinitionException)
                {
                    return new ReportFileModel(Path.GetFileNameWithoutExtension(path), path, null, null);
                }
            })
            .OrderBy(r => r.Name, StringComparer.OrdinalIgnoreCase)
            .ToList();

    private static string NameOf(ReportDocument document, string path) =>
        string.IsNullOrWhiteSpace(document.Name) ? Path.GetFileNameWithoutExtension(path) : document.Name;

    /// <summary>Adıyla alt rapor çözümü: çözümdeki dosyalardan (dosya adı ya da <c>name</c>).</summary>
    private static Func<string, ReportDocument?> Resolver(string root)
    {
        var cache = new Dictionary<string, ReportDocument?>(StringComparer.OrdinalIgnoreCase);
        IReadOnlyList<ReportFileModel>? files = null;
        return name =>
        {
            if (cache.TryGetValue(name, out ReportDocument? cached))
                return cached;
            files ??= ListReports(root);
            ReportFileModel? file = files.FirstOrDefault(f => string.Equals(f.Name, name, StringComparison.OrdinalIgnoreCase));
            ReportDocument? document = file is null ? null : ReportDocumentJson.Deserialize(File.ReadAllText(file.Path));
            cache[name] = document;
            return document;
        };
    }

    /// <summary>
    /// Yeni rapor iskeleti: başlık, sayfa başlığında sütun adları, detayda alanlar (en çok 8), rapor altlığında satır sayısı,
    /// sayfa altlığında Sayfa X / Y.
    /// </summary>
    public static ReportDocument NewReport(string name, ReportSourceModel source)
    {
        List<ReportFieldModel> fields = source.Fields.Take(8).ToList();
        var page = new ReportPage { Orientation = fields.Count > 5 ? PageOrientation.Landscape : PageOrientation.Portrait };
        double width = page.ContentWidth / Math.Max(1, fields.Count);

        TextItem Column(int index, string text, string? format = null, bool bold = false) => new()
        {
            X = Math.Round(index * width, 1),
            Width = Math.Round(width, 1),
            Height = 6,
            Text = text,
            Format = format,
            Bold = bold ? true : null,
            Align = fields[index].Type == ReportDataType.Number ? TextAlign.Right : null,
        };

        return new ReportDocument
        {
            Name = name,
            Title = name,
            DataSource = source.Name,
            Page = page,
            ReportHeader = new ReportBand { Height = 12, Items = [new TextItem { Width = page.ContentWidth, Height = 10, Text = name, FontSize = 16, Bold = true }] },
            PageHeader = new ReportBand
            {
                Height = 8,
                Items =
                [
                    .. fields.Select((f, i) => Column(i, f.Caption ?? f.Property, bold: true)),
                    new LineItem { Y = 7, Width = page.ContentWidth, Height = 0 },
                ],
            },
            Detail = new ReportBand { Height = 6, Items = [.. fields.Select((f, i) => Column(i, "{[" + f.Name + "]}", f.Format ?? DefaultFormat(f)))] },
            ReportFooter = new ReportBand { Height = 8, Items = [new TextItem { Y = 2, Width = page.ContentWidth, Height = 6, Text = "{Count()} kayıt", Bold = true }] },
            PageFooter = new ReportBand
            {
                Height = 8,
                Items = [new TextItem { Y = 2, Width = page.ContentWidth, Height = 6, Text = "Sayfa {PageNumber()} / {TotalPages()}", Align = TextAlign.Right, FontSize = 8 }],
            },
        };
    }

    private static string? DefaultFormat(ReportFieldModel field) => field.ClrType switch
    {
        "decimal" or "Decimal" or "double" or "Double" or "float" or "Single" => "N2",
        "DateTime" or "DateTimeOffset" or "DateOnly" => "d",
        _ => null,
    };

    /// <summary>
    /// Yeni rapor dosyasını yazar ve dosyanın projesine <c>&lt;EmbeddedResource Include="Reports\**\*.cfxreport" /&gt;</c>
    /// ekler (yoksa). Klasör verilmezse CanFx çözümünde Persistence/Reports, değilse çalışılan klasörde Reports.
    /// </summary>
    /// <param name="root">Çözümün (ya da çalışılan) kök klasörü.</param>
    /// <param name="name">Rapor adı (dosya adı).</param>
    /// <param name="source">Raporun veri kaynağı.</param>
    /// <param name="folder">Rapor klasörü; boşsa Persistence/Reports.</param>
    /// <param name="content">
    /// Hazır rapor JSON'u (Report Wizard'ın çıktısı); verilirse iskelet yerine yazılır. Yazılmadan önce okunur
    /// (biçim hatası <see cref="GeneratorException"/>), rapor adı ve veri kaynağı boşsa bu çağrıdakilerle tamamlanır.
    /// </param>
    public static GenerationPlan PlanNewReport(string root, string name, ReportSourceModel source, string? folder, string? content = null)
    {
        if (string.IsNullOrWhiteSpace(name) || name.IndexOfAny(Path.GetInvalidFileNameChars()) >= 0)
            throw new GeneratorException($"Geçersiz rapor adı: '{name}'.");

        string directory = folder is not null ? Path.GetFullPath(folder) : DefaultFolder(root);
        string path = Path.Combine(directory, name + ReportDocumentJson.Extension);
        var plan = new GenerationPlan();
        ReportDocument document;
        if (content is null)
        {
            document = NewReport(name, source);
        }
        else
        {
            try
            {
                document = ReportDocumentJson.Deserialize(content);
            }
            catch (ReportDefinitionException exception)
            {
                throw new GeneratorException($"Rapor içeriği geçersiz: {exception.Message}");
            }

            document.Name ??= name;
            document.DataSource ??= source.Name;
        }

        plan.AddFile(path, ReportDocumentJson.Serialize(document) + "\n");

        if (ProjectOf(directory) is { } project)
        {
            string xml = File.ReadAllText(project);
            if (!xml.Contains(".cfxreport", StringComparison.OrdinalIgnoreCase))
            {
                string relative = Path.GetRelativePath(Path.GetDirectoryName(project)!, directory).Replace('/', '\\');
                string item = $"""
                      <ItemGroup>
                        <!-- Rapor dosyaları derlemeye gömülür: AddDocuments(typeof(...).Assembly) yükler (canfxgen report). -->
                        <EmbeddedResource Include="{relative}\**\*.cfxreport" />
                      </ItemGroup>

                    """;
                int end = xml.LastIndexOf("</Project>", StringComparison.Ordinal);
                if (end > 0)
                    plan.Edit(project, "rapor dosyaları gömülü kaynak", text => new InjectResult(text[..end] + item + text[end..], null));
            }
        }

        return plan;
    }

    private static string DefaultFolder(string root)
    {
        try
        {
            return Path.Combine(SolutionLayout.FromRoot(root).Persistence, "Reports");
        }
        catch (GeneratorException)
        {
            return Path.Combine(Directory.GetCurrentDirectory(), "Reports");
        }
    }

    private static string? ProjectOf(string directory)
    {
        for (string? current = directory; current is not null; current = Path.GetDirectoryName(current))
        {
            if (Directory.Exists(current) && Directory.EnumerateFiles(current, "*.csproj").FirstOrDefault() is { } project)
                return project;
        }

        return null;
    }

    // ================================================================ denetim ve önizleme

    /// <summary>Rapor dosyasının bütün hataları (okuma, kaynak, tanım, alt raporlar).</summary>
    public static IReadOnlyList<string> Validate(string root, string file)
    {
        ReportDocument document;
        try
        {
            document = ReportDocumentJson.Deserialize(File.ReadAllText(file));
        }
        catch (ReportDefinitionException exception)
        {
            return [exception.Message];
        }

        // Temel rapor (BaseReport): çalışma zamanındaki gibi birleşmiş rapor denetlenir.
        Func<string, ReportDocument?> reports = Resolver(root);
        try
        {
            document = ReportDocumentInheritance.Resolve(document, reports);
        }
        catch (ReportDefinitionException exception)
        {
            return [exception.Message];
        }

        IReadOnlyList<ReportSourceModel> sources = ReadSources(root);
        if (Source(sources, document.DataSource) is not { } source)
            return [MissingSource(document.DataSource, sources)];
        return ReportDocumentJson.Validate(document, ToFields(source), sourceFields: SourceFields(sources), reports: reports);
    }

    /// <summary>
    /// Sahte veriyle önizleme: kaynağın alanlarına adlarından tahmin edilen değerler (CanFx.FakeData), alt raporların
    /// kaynaklarına da. Değeri verilmeyen zorunlu parametrelere örnek değer konur (uyarı olarak döner).
    /// </summary>
    public static ReportPreview Preview(string root, string file, ReportPreviewOptions options)
    {
        ArgumentNullException.ThrowIfNull(options);
        Func<string, ReportDocument?> reports = Resolver(root);
        ReportDocument document;
        try
        {
            document = ReportDocumentInheritance.Resolve(ReportDocumentJson.Deserialize(File.ReadAllText(file)), reports);
        }
        catch (ReportDefinitionException exception)
        {
            throw new GeneratorException(exception.Message);
        }

        IReadOnlyList<ReportSourceModel> sources = ReadSources(root);
        ReportSourceModel source = Source(sources, document.DataSource) ?? throw new GeneratorException(MissingSource(document.DataSource, sources));

        var data = new ReportDocumentSources { Reports = reports };
        foreach (ReportSourceModel other in sources)
            data.Data[other.Name] = FakeRows(other, options.Count, options.Seed);

        var warnings = new List<string>();
        Dictionary<string, object?> parameters = SampleParameters(document, options.Parameters, warnings);
        CultureInfo culture = options.Culture is null ? CultureInfo.CurrentCulture : CultureInfo.GetCultureInfo(options.Culture);
        ReportFontCollection fonts = new();
        if ((options.Fonts ?? FontsDirectory(root, file)) is { } fontsDirectory && Directory.Exists(fontsDirectory))
            fonts.AddDirectory(fontsDirectory);
        if (options.DownloadFonts)
            DownloadFonts(document, fonts, options.FontCache, warnings);
        if (!string.IsNullOrWhiteSpace(document.Font) && !fonts.Contains(document.Font))
            warnings.Add($"'{document.Font}' yazı tipi bulunamadı (Fonts klasörü{(options.DownloadFonts ? ", Google Fonts" : string.Empty)}): önizleme Helvetica ile.");

        var engine = new ReportDocumentEngine(new ReportEngineOptions { Culture = culture }, fonts);
        PrintedDocument printed = engine.Render(document, data.Data[source.Name], parameters, options.Culture is null ? null : culture, data);

        ReportDocumentFormat format = (options.Pdf ? "pdf" : options.Format).ToLowerInvariant() switch
        {
            "pdf" => ReportDocumentFormat.Pdf,
            "xlsx" => ReportDocumentFormat.Xlsx,
            "csv" => ReportDocumentFormat.Csv,
            "html" => ReportDocumentFormat.Html,
            "docx" => ReportDocumentFormat.Docx,
            "xls" => ReportDocumentFormat.Xls,
            "rtf" => ReportDocumentFormat.Rtf,
            "mht" => ReportDocumentFormat.Mht,
            "txt" or "text" => ReportDocumentFormat.Text,
            string other => throw new GeneratorException($"--format html, pdf, xlsx, xls, csv, docx, rtf, mht ya da txt olmalı: {other}"),
        };
        string output = options.Output ?? Path.Combine(Path.GetTempPath(), "canfxgen-preview", Path.GetFileNameWithoutExtension(file) + ReportDocumentExporter.FileExtension(format));
        Directory.CreateDirectory(Path.GetDirectoryName(Path.GetFullPath(output))!);
        File.WriteAllBytes(output, ReportDocumentExporter.Export(printed, format, fonts));
        return new ReportPreview(Path.GetFullPath(output), printed.Pages.Count, printed.RowCount, warnings);
    }

    /// <summary>Raporun kullandığı, yerelde olmayan aileler Google Fonts'tan (önbellek klasörüne) iner; ağ yoksa uyarı.</summary>
    private static void DownloadFonts(ReportDocument document, ReportFontCollection fonts, string? cache, List<string> warnings)
    {
        var settings = new GoogleFontsOptions { RenderTimeout = TimeSpan.FromSeconds(60) };
        if (!string.IsNullOrWhiteSpace(cache))
            settings.CacheDirectory = cache;
        try
        {
            using var library = new GoogleFontLibrary(fonts, settings);
            library.EnsureAsync([document]).GetAwaiter().GetResult();
        }
        catch (Exception exception) when (exception is HttpRequestException or IOException or UnauthorizedAccessException or InvalidOperationException)
        {
            warnings.Add($"Google Fonts'a ulaşılamadı: {exception.Message}");
        }
    }

    /// <summary>
    /// Google Fonts kataloğu (tasarımcının yazı tipi seçicisi): <paramref name="search"/> adında geçenler, popülerlik sırasıyla;
    /// indirilmiş olanlar işaretli.
    /// </summary>
    public static IReadOnlyList<ReportFontFamilyInfo> GoogleFonts(string? search, string? cache)
    {
        var settings = new GoogleFontsOptions();
        if (!string.IsNullOrWhiteSpace(cache))
            settings.CacheDirectory = cache;
        using var library = new GoogleFontLibrary(new ReportFontCollection(), settings);
        try
        {
            return [.. library.CatalogAsync().GetAwaiter().GetResult()
                .Where(f => string.IsNullOrWhiteSpace(search) || f.Family.Contains(search.Trim(), StringComparison.OrdinalIgnoreCase))
                .OrderBy(f => f.Popularity == 0 ? int.MaxValue : f.Popularity).ThenBy(f => f.Family, StringComparer.OrdinalIgnoreCase)];
        }
        catch (Exception exception) when (exception is HttpRequestException or IOException or InvalidOperationException)
        {
            throw new GeneratorException($"Google Fonts kataloğu alınamadı: {exception.Message}");
        }
    }

    /// <summary>Aileyi Google Fonts'tan önbellek klasörüne indirir (önizleme ve uygulama aynı klasörü kullanabilir).</summary>
    public static bool InstallGoogleFont(string family, string? cache)
    {
        var settings = new GoogleFontsOptions();
        if (!string.IsNullOrWhiteSpace(cache))
            settings.CacheDirectory = cache;
        using var library = new GoogleFontLibrary(new ReportFontCollection(), settings);
        try
        {
            return library.InstallAsync(family).GetAwaiter().GetResult();
        }
        catch (Exception exception) when (exception is HttpRequestException or IOException or UnauthorizedAccessException)
        {
            throw new GeneratorException($"'{family}' indirilemedi: {exception.Message}");
        }
    }

    /// <summary>Rapor dosyasının klasöründen kök klasöre kadar ilk <c>Fonts</c> klasörü.</summary>
    private static string? FontsDirectory(string root, string file)
    {
        string top = Path.GetFullPath(root);
        for (string? current = Path.GetDirectoryName(Path.GetFullPath(file)); current is not null; current = Path.GetDirectoryName(current))
        {
            string candidate = Path.Combine(current, "Fonts");
            if (Directory.Exists(candidate))
                return candidate;
            if (string.Equals(current.TrimEnd(Path.DirectorySeparatorChar), top.TrimEnd(Path.DirectorySeparatorChar), StringComparison.Ordinal))
                break;
        }

        return null;
    }

    private static ReportSourceModel? Source(IReadOnlyList<ReportSourceModel> sources, string? name) =>
        sources.FirstOrDefault(s => string.Equals(s.Name, name, StringComparison.OrdinalIgnoreCase));

    private static string MissingSource(string? name, IReadOnlyList<ReportSourceModel> sources) =>
        string.IsNullOrWhiteSpace(name)
            ? "Raporun veri kaynağı (dataSource) boş."
            : $"'{name}' veri kaynağı bulunamadı: [ReportSource(\"{name}\")] ile işaretli tip yok. Kaynaklar: {(sources.Count == 0 ? "(yok)" : string.Join(", ", sources.Select(s => s.Name)))}.";

    private static Dictionary<string, IReadOnlyList<ReportField>> SourceFields(IReadOnlyList<ReportSourceModel> sources) =>
        sources.ToDictionary(s => s.Name, ToFields, StringComparer.OrdinalIgnoreCase);

    /// <summary>
    /// Sahte satırlar. Kimlik alanı (<c>id</c>) 1, 2, 3 ...; <c>...Id</c> sayı alanları 1..N arası (ana ve alt rapor eşleşsin);
    /// kategori benzeri metinler (kategori, durum, ülke ...) az sayıda farklı değer alır (gruplar görünsün).
    /// </summary>
    public static ReportDataSet FakeRows(ReportSourceModel source, int count, ulong seed)
    {
        var fake = new Fake(seed);
        var rows = new List<object?[]>(count);
        for (int i = 0; i < count; i++)
        {
            var row = new FakeRow(i);
            var values = new object?[source.Fields.Count];
            for (int f = 0; f < source.Fields.Count; f++)
            {
                ReportFieldModel field = source.Fields[f];
                values[f] = FakeValue(source, field, i, count, fake, row);
                row.Set(field.Property, values[f]);
            }

            rows.Add(values);
        }

        return new ReportDataSet(ToFields(source), rows);
    }

    private static object? FakeValue(ReportSourceModel source, ReportFieldModel field, int index, int count, Fake fake, FakeRow row)
    {
        string lower = field.Property.ToLowerInvariant();
        if (field.Type == ReportDataType.Number && lower == "id")
            return index + 1;
        if (field.Type == ReportDataType.Number && lower.EndsWith("id", StringComparison.Ordinal))
            return fake.For(source.Name, index, field.Property).Random.Int(1, Math.Max(1, count));

        bool category = field.Type == ReportDataType.String && field.EnumValues is null && CategoryHints.Any(h => lower.Contains(h, StringComparison.Ordinal));
        Fake scoped = fake.For(source.Name, category ? index % 5 : index, field.Property);
        string kind = FakeKinds.Guess(field.Property, field.ClrType, field.EnumValues);
        try
        {
            object? value = FakeKinds.Generate(kind, scoped, row);
            return field.EnumValues is not null ? value?.ToString() : FakeKinds.ConvertTo(value, field.ClrType);
        }
        catch (Exception exception) when (exception is FormatException or InvalidCastException or OverflowException or ArgumentException)
        {
            return null; // tahmin edilen tür bu tipe uymadı: boş bırakılır
        }
    }

    /// <summary>Verilen değerler; verilmeyen zorunlu parametrelere ilk seçenek ya da tipine göre örnek değer.</summary>
    private static Dictionary<string, object?> SampleParameters(ReportDocument document, IReadOnlyDictionary<string, string> supplied, List<string> warnings)
    {
        var values = new Dictionary<string, object?>(StringComparer.OrdinalIgnoreCase);
        foreach ((string key, string value) in supplied)
            values[key] = value;

        foreach (ReportParameter parameter in document.Parameters)
        {
            if (values.ContainsKey(parameter.Name) || parameter.AllowNull || parameter.DefaultValue is not null || !string.IsNullOrWhiteSpace(parameter.DefaultExpression))
                continue;
            object? sample = parameter.Options.FirstOrDefault()?.Value ?? parameter.Type switch
            {
                ReportDataType.Number => 1,
                ReportDataType.Date => DateTime.Today.ToString("yyyy-MM-dd", CultureInfo.InvariantCulture),
                ReportDataType.Boolean => true,
                _ => "örnek",
            };
            values[parameter.Name] = parameter.MultiValue ? new[] { sample } : sample;
            warnings.Add($"'{parameter.DisplayName}' parametresine örnek değer verildi: {sample}");
        }

        return values;
    }

    /// <summary>Parametreler: <c>"baslangic=2025-01-01; ulke=TR"</c>.</summary>
    public static Dictionary<string, string> ParseParameters(string? text)
    {
        var result = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
        if (string.IsNullOrWhiteSpace(text))
            return result;
        foreach (string part in text.Split(';', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries))
        {
            int equals = part.IndexOf('=', StringComparison.Ordinal);
            if (equals <= 0)
                throw new GeneratorException($"Parametre 'ad=değer' biçiminde olmalı: {part}");
            result[part[..equals].Trim()] = part[(equals + 1)..].Trim();
        }

        return result;
    }

    private static IEnumerable<string> Files(string directory, string pattern)
    {
        foreach (string file in Directory.EnumerateFiles(directory, pattern))
            yield return file;
        foreach (string child in Directory.EnumerateDirectories(directory))
        {
            if (IgnoredDirectories.Contains(Path.GetFileName(child), StringComparer.OrdinalIgnoreCase))
                continue;
            foreach (string file in Files(child, pattern))
                yield return file;
        }
    }
}

/// <summary>Önizleme ayarları.</summary>
public sealed record ReportPreviewOptions
{
    /// <summary>Sahte satır sayısı.</summary>
    public int Count { get; init; } = 50;

    /// <summary>Tohum (aynı tohum → aynı veri).</summary>
    public ulong Seed { get; init; } = Fake.DefaultSeed;

    /// <summary>PDF (yoksa <see cref="Format"/>).</summary>
    public bool Pdf { get; init; }

    /// <summary>Çıktı biçimi: <c>html</c>, <c>pdf</c>, <c>xlsx</c>, <c>xls</c>, <c>csv</c>, <c>docx</c>, <c>rtf</c>, <c>mht</c>, <c>txt</c>.</summary>
    public string Format { get; init; } = "html";

    /// <summary>
    /// TrueType yazı tiplerinin klasörü; boşsa rapor dosyasının klasöründen yukarı doğru ilk <c>Fonts</c> klasörü
    /// (uygulamada <c>AddFonts</c> ile verilenlerle aynı dosyalar).
    /// </summary>
    public string? Fonts { get; init; }

    /// <summary>Raporun kullandığı, yerelde olmayan yazı tiplerini Google Fonts'tan indir (ağ gerekir).</summary>
    public bool DownloadFonts { get; init; }

    /// <summary>Google Fonts önbellek klasörü; boşsa kullanıcının yerel uygulama verisi altında <c>CanFx/google-fonts</c>.</summary>
    public string? FontCache { get; init; }

    /// <summary>Basılacak kültür (<c>en-US</c>); boşsa raporun kültürü ya da makinenin.</summary>
    public string? Culture { get; init; }

    /// <summary>Çıktı dosyası; boşsa geçici klasörde.</summary>
    public string? Output { get; init; }

    public IReadOnlyDictionary<string, string> Parameters { get; init; } = new Dictionary<string, string>();
}
