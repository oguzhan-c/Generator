// ReportAutoLayout.cs: veri kaynağının şemasından otomatik rapor: alan seçimi ve sırası, sütun genişlikleri, gruplar, toplamlar.
using CanFx.Reporting;
using CanFx.Reporting.Documents;
using PageOrientation = CanFx.Reporting.Documents.PageOrientation;

namespace CanFx.Generator.Engine;

/// <summary>Otomatik rapor seçenekleri (<c>canfxgen report auto</c>). Boş bırakılan her şeyi algoritma seçer.</summary>
public sealed record ReportAutoOptions
{
    /// <summary>Raporun başlığı; boşsa rapor adı.</summary>
    public string? Title { get; init; }

    /// <summary>Sütun olacak alanlar (rapordaki ya da C# adıyla), bu sırayla. Boşsa algoritma seçer ve sıralar.</summary>
    public IReadOnlyList<string> Fields { get; init; } = [];

    /// <summary>Gruplanacak alanlar, dıştan içe. Grup alanı sütun olarak basılmaz (başlığında görünür).</summary>
    public IReadOnlyList<string> Groups { get; init; } = [];

    /// <summary>Sayısal alanların toplamları grup ve rapor altlığına yazılır.</summary>
    public bool Totals { get; init; } = true;

    /// <summary>Sayfa yönü; boşsa sütunlar dikey sayfaya sığmıyorsa yatay seçilir.</summary>
    public PageOrientation? Orientation { get; init; }
}

/// <summary>Otomatik raporun bir sütunu (mm).</summary>
/// <param name="Field">Alanın rapordaki adı.</param>
/// <param name="Caption">Sütun başlığı.</param>
/// <param name="X">Sol kenarı.</param>
/// <param name="Width">Genişliği.</param>
public sealed record ReportAutoColumn(string Field, string Caption, double X, double Width);

/// <summary>Algoritmanın kararı: sihirbaz bunu gösterir, kullanıcı değiştirip yeniden ister.</summary>
/// <param name="Columns">Sütunlar, soldan sağa.</param>
/// <param name="Groups">Gruplar, dıştan içe.</param>
/// <param name="GroupCandidates">Gruplamaya uygun görünen alanlar (enum ve kategori benzeri metinler).</param>
/// <param name="Totals">Toplamı alınan alanlar.</param>
/// <param name="Skipped">Sayfaya sığmadığı için çıkarılan alanlar.</param>
/// <param name="Orientation">Sayfa yönü.</param>
/// <param name="FontSize">Satırların yazı boyutu (punto).</param>
public sealed record ReportAutoPlan(
    IReadOnlyList<ReportAutoColumn> Columns,
    IReadOnlyList<string> Groups,
    IReadOnlyList<string> GroupCandidates,
    IReadOnlyList<string> Totals,
    IReadOnlyList<string> Skipped,
    PageOrientation Orientation,
    double FontSize);

/// <summary>
/// Şemadan rapor üretir. Kaynağın nereden geldiği (entity, tablo) önemli değildir: girdi <see cref="ReportSourceModel"/>.
/// Adımlar: anahtar / denetim / ikili alanlar elenir; alanlar ad → metin → seçenek → tarih → sayı sırasına dizilir;
/// her sütuna türüne ve başlığına göre en az genişlik verilir, sığmazsa yatay sayfa, sonra küçük yazı, o da yetmezse
/// sondaki sütunlar çıkarılır; artan yer metin sütunlarına dağıtılır; sayısal alanların toplamı altlıklara yazılır.
/// </summary>
public static class ReportAutoLayout
{
    private const double BaseFontSize = 9;

    private static readonly string[] AuditFields =
    [
        "CreatedAt", "CreatedDate", "CreatedBy", "UpdatedAt", "UpdatedDate", "UpdatedBy", "ModifiedAt", "ModifiedDate", "ModifiedBy",
        "DeletedAt", "DeletedDate", "DeletedBy", "IsDeleted", "RowVersion", "ConcurrencyStamp",
    ];

    private static readonly string[] NameHints = ["name", "title", "code", "customer", "product", "subject"];

    private static readonly string[] LongTextHints = ["description", "note", "address", "comment", "summary", "detail", "message", "text", "content"];

    private static readonly string[] CategoryHints = ["category", "type", "status", "group", "segment", "region", "country", "city", "brand", "department"];

    // Toplamı anlamsız sayılar: yıl, sıra, oran, birim fiyat, koordinat...
    private static readonly string[] NoTotalHints =
    [
        "year", "month", "week", "day", "code", "age", "rate", "percent", "ratio", "price", "latitude", "longitude", "phone", "zip", "postal",
        "index", "level", "tier", "version", "rank", "number",
    ];

    /// <summary>Algoritmanın kararı: sütunlar ve genişlikleri, gruplar, toplamlar, sayfa yönü.</summary>
    /// <exception cref="GeneratorException">İstenen alan kaynakta yok ya da basılacak alan kalmadı.</exception>
    public static ReportAutoPlan Plan(ReportSourceModel source, ReportAutoOptions options)
    {
        ArgumentNullException.ThrowIfNull(source);
        ArgumentNullException.ThrowIfNull(options);

        List<ReportFieldModel> groups = options.Groups.Select(name => Find(source, name)).Distinct().ToList();
        List<ReportFieldModel> fields = options.Fields.Count > 0
            ? options.Fields.Select(name => Find(source, name)).Distinct().ToList()
            : source.Fields.Where(f => !IsHidden(f)).OrderBy(Rank).ToList();
        fields.RemoveAll(groups.Contains);
        if (fields.Count == 0)
            throw new GeneratorException($"'{source.Name}' kaynağında rapora girecek alan yok.");

        (PageOrientation Orientation, double FontSize)[] attempts = options.Orientation is { } chosen
            ? [(chosen, 9), (chosen, 8), (chosen, 7)]
            : [(PageOrientation.Portrait, 9), (PageOrientation.Landscape, 9), (PageOrientation.Landscape, 8), (PageOrientation.Landscape, 7)];

        PageOrientation orientation = attempts[^1].Orientation;
        double fontSize = attempts[^1].FontSize;
        foreach ((PageOrientation Orientation, double FontSize) attempt in attempts)
        {
            double available = new ReportPage { Orientation = attempt.Orientation }.ContentWidth;
            if (fields.Sum(f => MinimumWidth(f, attempt.FontSize)) <= available)
            {
                orientation = attempt.Orientation;
                fontSize = attempt.FontSize;
                break;
            }
        }

        double content = new ReportPage { Orientation = orientation }.ContentWidth;
        var skipped = new List<string>();
        while (fields.Count > 1 && fields.Sum(f => MinimumWidth(f, fontSize)) > content)
        {
            skipped.Insert(0, fields[^1].Name);
            fields.RemoveAt(fields.Count - 1);
        }

        // Artan yer esnek (metin) sütunlara ağırlıklarıyla dağıtılır; esnek sütun yoksa eşit.
        double[] minimums = [.. fields.Select(f => Math.Min(content, MinimumWidth(f, fontSize)))];
        double[] flex = [.. fields.Select(Flex)];
        double extra = Math.Max(0, content - minimums.Sum());
        double flexTotal = flex.Sum();
        var columns = new List<ReportAutoColumn>();
        double x = 0;
        for (int i = 0; i < fields.Count; i++)
        {
            double share = flexTotal > 0 ? extra * flex[i] / flexTotal : extra / fields.Count;
            double width = i == fields.Count - 1 ? content - x : Math.Round(minimums[i] + share, 1);
            columns.Add(new ReportAutoColumn(fields[i].Name, Caption(fields[i]), Math.Round(x, 1), Math.Round(width, 1)));
            x += width;
        }

        List<string> totals = options.Totals ? [.. fields.Where(HasTotal).Select(f => f.Name)] : [];
        List<string> candidates = [.. source.Fields.Where(IsGroupCandidate).Select(f => f.Name)];
        return new ReportAutoPlan(columns, [.. groups.Select(g => g.Name)], candidates, totals, skipped, orientation, fontSize);
    }

    /// <summary>Otomatik rapor: başlık, sütun adları, gruplar, satırlar, toplamlar, Sayfa X / Y.</summary>
    /// <exception cref="GeneratorException">İstenen alan kaynakta yok ya da basılacak alan kalmadı.</exception>
    public static ReportDocument Build(string name, ReportSourceModel source, ReportAutoOptions options)
    {
        ReportAutoPlan plan = Plan(source, options);
        Dictionary<string, ReportFieldModel> byName = source.Fields.ToDictionary(f => f.Name, StringComparer.Ordinal);
        var page = new ReportPage { Orientation = plan.Orientation };
        double content = page.ContentWidth;
        double? size = plan.FontSize < BaseFontSize ? plan.FontSize : null;
        double row = plan.FontSize < BaseFontSize ? 5 : 6;
        var totals = new HashSet<string>(plan.Totals, StringComparer.Ordinal);
        double labelWidth = plan.Columns.FirstOrDefault(c => totals.Contains(c.Field))?.X ?? content;

        TextAlign? Align(ReportFieldModel field) => field.Type switch
        {
            ReportDataType.Number => TextAlign.Right,
            ReportDataType.Boolean => TextAlign.Center,
            _ => null,
        };

        ReportItem Header(ReportAutoColumn column) => new TextItem
        {
            X = column.X, Y = 1, Width = column.Width, Height = row, Text = column.Caption, Bold = true, FontSize = size,
            Background = "#E8EEF9", Align = Align(byName[column.Field]),
        };

        ReportItem Cell(ReportAutoColumn column)
        {
            ReportFieldModel field = byName[column.Field];
            if (field.Type == ReportDataType.Boolean)
                return new CheckBoxItem { X = Math.Round(column.X + ((column.Width - 4) / 2), 1), Y = 1, Width = 4, Height = 4, Checked = "[" + field.Name + "]" };
            return new TextItem
            {
                X = column.X, Width = column.Width, Height = row, Text = "{[" + field.Name + "]}", Format = field.Format ?? DefaultFormat(field),
                Align = Align(field), FontSize = size,
            };
        }

        // Toplam satırı: solda etiket, toplamlar kendi sütunlarının altında.
        List<ReportItem> TotalRow(string label, double y)
        {
            var items = new List<ReportItem>();
            if (labelWidth >= 20)
                items.Add(new TextItem { Y = y, Width = labelWidth, Height = row, Text = label, Bold = true, FontSize = size });
            foreach (ReportAutoColumn column in plan.Columns.Where(c => totals.Contains(c.Field)))
            {
                ReportFieldModel field = byName[column.Field];
                items.Add(new TextItem
                {
                    X = column.X, Y = y, Width = column.Width, Height = row, Text = "{Sum([" + field.Name + "])}", Format = field.Format ?? DefaultFormat(field),
                    Align = TextAlign.Right, Bold = true, FontSize = size,
                });
            }

            return items;
        }

        var groups = new List<ReportGroup>();
        for (int i = 0; i < plan.Groups.Count; i++)
        {
            ReportFieldModel field = byName[plan.Groups[i]];
            double indent = i * 4;
            groups.Add(new ReportGroup("[" + field.Name + "]")
            {
                Header = new ReportBand
                {
                    Height = 8,
                    Items = [new TextItem { X = indent, Y = 1, Width = content - indent, Height = 6, Text = Caption(field) + ": {[" + field.Name + "]}", Bold = true, FontSize = 10 }],
                },
                Footer = totals.Count == 0 ? null : new ReportBand { Height = row + 2, Items = TotalRow("{[" + field.Name + "]}", 1) },
            });
        }

        string title = string.IsNullOrWhiteSpace(options.Title) ? name : options.Title;
        return new ReportDocument
        {
            Name = name,
            Title = title,
            DataSource = source.Name,
            Page = page,
            ReportHeader = new ReportBand { Height = 12, Items = [new TextItem { Width = content, Height = 10, Text = title, FontSize = 16, Bold = true }] },
            PageHeader = new ReportBand { Height = row + 2, Items = [.. plan.Columns.Select(Header)] },
            Groups = groups,
            Detail = new ReportBand { Height = row, Items = [.. plan.Columns.Select(Cell)] },
            ReportFooter = new ReportBand
            {
                Height = row + 4,
                Items = [new LineItem { Y = 1, Width = content, Height = 0 }, .. TotalRow("{Count()} kayıt", 3)],
            },
            PageFooter = new ReportBand
            {
                Height = 8,
                Items = [new TextItem { Y = 2, Width = content, Height = 6, Text = "Sayfa {PageNumber()} / {TotalPages()}", Align = TextAlign.Right, FontSize = 8 }],
            },
        };
    }

    private static ReportFieldModel Find(ReportSourceModel source, string name) =>
        source.Fields.FirstOrDefault(f => string.Equals(f.Name, name.Trim(), StringComparison.OrdinalIgnoreCase) || string.Equals(f.Property, name.Trim(), StringComparison.OrdinalIgnoreCase))
        ?? throw new GeneratorException($"'{source.Name}' kaynağında '{name}' alanı yok. Alanlar: {string.Join(", ", source.Fields.Select(f => f.Name))}.");

    private static string Caption(ReportFieldModel field) => string.IsNullOrWhiteSpace(field.Caption) ? Readable(field.Property) : field.Caption;

    /// <summary>Başlığı olmayan alan için okunur ad: <c>UnitsInStock</c> → <c>Units in stock</c> (kısaltmalar korunur: <c>ID</c>).</summary>
    internal static string Readable(string name)
    {
        var text = new System.Text.StringBuilder(name.Length + 4);
        for (int i = 0; i < name.Length; i++)
        {
            char c = name[i];
            if (c is '_' or '-')
            {
                if (text.Length > 0 && text[^1] != ' ')
                    text.Append(' ');
                continue;
            }

            bool upper = char.IsUpper(c);
            bool startsWord = i > 0 && upper && (char.IsLower(name[i - 1]) || char.IsDigit(name[i - 1]) || (i + 1 < name.Length && char.IsLower(name[i + 1]) && char.IsUpper(name[i - 1])));
            if (startsWord && text.Length > 0 && text[^1] != ' ')
                text.Append(' ');
            bool acronym = upper && ((i + 1 < name.Length && char.IsUpper(name[i + 1])) || (i > 0 && char.IsUpper(name[i - 1]) && (i + 1 == name.Length || !char.IsLower(name[i + 1]))));
            text.Append(text.Length == 0 ? char.ToUpperInvariant(c) : upper && !acronym ? char.ToLowerInvariant(c) : c);
        }

        return text.ToString().Trim();
    }

    private static bool Hints(ReportFieldModel field, string[] hints) =>
        hints.Any(h => field.Property.Contains(h, StringComparison.OrdinalIgnoreCase));

    /// <summary>Varsayılan olarak rapora girmeyenler: anahtarlar (Id, XxxId), denetim alanları, ikili veri.</summary>
    private static bool IsHidden(ReportFieldModel field) =>
        string.Equals(field.Property, "Id", StringComparison.OrdinalIgnoreCase)
        || (field.Property.Length > 2 && field.Property.EndsWith("Id", StringComparison.Ordinal))
        || AuditFields.Contains(field.Property, StringComparer.OrdinalIgnoreCase)
        || field.ClrType.EndsWith("[]", StringComparison.Ordinal);

    private static bool IsLongText(ReportFieldModel field) => field.Type == ReportDataType.String && field.EnumValues is null && Hints(field, LongTextHints);

    private static bool IsNameLike(ReportFieldModel field) => field.Type == ReportDataType.String && field.EnumValues is null && Hints(field, NameHints);

    private static bool IsGroupCandidate(ReportFieldModel field) =>
        !IsHidden(field) && (field.EnumValues is not null || (field.Type == ReportDataType.String && Hints(field, CategoryHints)));

    private static bool HasTotal(ReportFieldModel field) => field.Type == ReportDataType.Number && !Hints(field, NoTotalHints);

    /// <summary>Sıra: ad benzeri → metin → uzun metin → seçenek → evet/hayır → tarih → sayı (sayılar sağda toplanır).</summary>
    private static int Rank(ReportFieldModel field) => field.Type switch
    {
        ReportDataType.Number => 6,
        ReportDataType.Date => 5,
        ReportDataType.Boolean => 4,
        _ when field.EnumValues is not null => 3,
        _ when IsNameLike(field) => 0,
        _ when IsLongText(field) => 2,
        _ => 1,
    };

    /// <summary>Sütunun en az genişliği (mm): içeriğin türüne ve başlığın uzunluğuna göre; küçük yazıda oranla daralır.</summary>
    private static double MinimumWidth(ReportFieldModel field, double fontSize)
    {
        double value = field.Type switch
        {
            ReportDataType.Number => 20,
            ReportDataType.Date => 24,
            ReportDataType.Boolean => 12,
            _ when field.EnumValues is not null => 24,
            _ when IsLongText(field) => 40,
            _ when IsNameLike(field) => 32,
            _ => 26,
        };
        double caption = (Caption(field).Length * 1.9) + 3; // 9 punto kalın yazıda harf başına yaklaşık 1,9 mm
        return Math.Round(Math.Max(value, caption) * fontSize / BaseFontSize, 1);
    }

    /// <summary>Artan yerden pay: uzun metin en çok, sayı / tarih / evet-hayır hiç.</summary>
    private static double Flex(ReportFieldModel field) => field.Type switch
    {
        ReportDataType.Number or ReportDataType.Date or ReportDataType.Boolean => 0,
        _ when field.EnumValues is not null => 0.5,
        _ when IsLongText(field) => 4,
        _ when IsNameLike(field) => 2,
        _ => 1.5,
    };

    private static string? DefaultFormat(ReportFieldModel field) => field.ClrType switch
    {
        "decimal" or "Decimal" or "double" or "Double" or "float" or "Single" => "N2",
        "DateTime" or "DateTimeOffset" or "DateOnly" => "d",
        _ => null,
    };
}
