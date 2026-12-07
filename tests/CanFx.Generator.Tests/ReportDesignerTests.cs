// ReportDesignerTests.cs: canfxgen report: kaynakların okunması, yeni rapor, denetim, sahte veriyle önizleme.
using CanFx.Generator.Engine;
using CanFx.Reporting;
using CanFx.Reporting.Documents;
using PageOrientation = CanFx.Reporting.Documents.PageOrientation;

namespace CanFx.Generator.Tests;

public sealed class ReportDesignerTests
{
    private const string Sources = """
        using CanFx.Reporting;

        namespace Shop.Persistence.Reports;

        public enum OrderStatus { Draft, Paid, Shipped }

        [ReportSource("orders", Caption = "Siparişler")]
        public sealed record OrderRow(
            int Id,
            [property: ReportField(Caption = "Müşteri")] string Customer,
            DateTime OrderDate,
            OrderStatus Status,
            [property: ReportField(Hidden = true)] Guid TenantId);

        [CanFx.Reporting.ReportSourceAttribute("lines")]
        public sealed class OrderLineRow
        {
            public int OrderId { get; init; }

            public string Product { get; init; } = "";

            [ReportField(Caption = "Tutar", Format = "N2")]
            public decimal? Amount { get; init; }

            public bool IsGift => false;

            public static int Ignored { get; set; }

            private string Secret { get; set; } = "";
        }
        """;

    private static TestSolution Solution()
    {
        var solution = new TestSolution();
        solution.Write("src/Shop.Persistence/Shop.Persistence.csproj", "<Project Sdk=\"Microsoft.NET.Sdk\">\n</Project>\n");
        solution.Write("src/Shop.Persistence/Reports/Rows.cs", Sources);
        return solution;
    }

    [Fact]
    public void Sources_are_read_from_marked_types_without_compiling()
    {
        using TestSolution solution = Solution();

        IReadOnlyList<ReportSourceModel> sources = ReportDesigner.ReadSources(solution.Root);

        Assert.Equal(["lines", "orders"], sources.Select(s => s.Name));
        ReportSourceModel orders = sources[1];
        Assert.Equal("Siparişler", orders.Caption);
        Assert.Equal(["id", "customer", "orderDate", "status"], orders.Fields.Select(f => f.Name)); // gizli alan yok
        Assert.Equal("Müşteri", orders.Fields[1].Caption);
        Assert.Equal(ReportDataType.Date, orders.Fields[2].Type);
        Assert.Equal(["Draft", "Paid", "Shipped"], orders.Fields[3].EnumValues);
        Assert.Equal(ReportDataType.String, orders.Fields[3].Type);

        ReportSourceModel lines = sources[0];
        Assert.Equal(["orderId", "product", "amount", "isGift"], lines.Fields.Select(f => f.Name)); // static ve private yok
        Assert.Equal((ReportDataType.Number, "decimal", "Tutar", "N2"), (lines.Fields[2].Type, lines.Fields[2].ClrType, lines.Fields[2].Caption, lines.Fields[2].Format));
        Assert.Equal(ReportDataType.Boolean, lines.Fields[3].Type);
    }

    [Fact]
    public void New_report_is_written_embedded_and_valid()
    {
        using TestSolution solution = Solution();
        ReportSourceModel orders = ReportDesigner.ReadSources(solution.Root).Single(s => s.Name == "orders");

        IReadOnlyList<ChangeResult> results = ReportDesigner.PlanNewReport(solution.Root, "Siparisler", orders, folder: null).Apply();

        Assert.All(results, r => Assert.NotEqual(ChangeKind.Failed, r.Kind));
        string file = Path.Combine(solution.Root, "src/Shop.Persistence/Reports/Siparisler.cfxreport");
        Assert.True(File.Exists(file));
        Assert.Contains("<EmbeddedResource Include=\"Reports\\**\\*.cfxreport\" />", solution.Read("src/Shop.Persistence/Shop.Persistence.csproj"), StringComparison.Ordinal);
        Assert.Empty(ReportDesigner.Validate(solution.Root, file));

        ReportDocument document = ReportDocumentJson.Deserialize(File.ReadAllText(file));
        Assert.Equal("orders", document.DataSource);
        Assert.Contains(document.PageHeader!.Items.OfType<TextItem>(), t => t.Text == "Müşteri");

        // İkinci kez: dosya var, üzerine yazılmaz; proje satırı tekrar eklenmez.
        ReportDesigner.PlanNewReport(solution.Root, "Siparisler2", orders, folder: null).Apply();
        string project = solution.Read("src/Shop.Persistence/Shop.Persistence.csproj");
        Assert.Equal(1, project.Split(".cfxreport").Length - 1);
    }

    [Fact]
    public void Auto_report_orders_fields_fits_the_page_and_is_valid()
    {
        using TestSolution solution = Solution();
        ReportSourceModel orders = ReportDesigner.ReadSources(solution.Root).Single(s => s.Name == "orders");

        ReportAutoPlan plan = ReportAutoLayout.Plan(orders, new ReportAutoOptions());

        // Anahtar (id) girmez; ad benzeri alan başta, tarih sonda. Sütunlar sayfanın iç genişliğini tam doldurur.
        Assert.Equal(["customer", "status", "orderDate"], plan.Columns.Select(c => c.Field));
        Assert.Equal(PageOrientation.Portrait, plan.Orientation);
        Assert.Equal(new ReportPage().ContentWidth, plan.Columns[^1].X + plan.Columns[^1].Width, 1);
        Assert.Contains("status", plan.GroupCandidates);

        var options = new ReportAutoOptions { Groups = ["Status"] };
        ReportDocument document = ReportAutoLayout.Build("Siparisler", orders, options);
        Assert.Equal("[status]", Assert.Single(document.Groups).Expression);
        Assert.DoesNotContain(document.Detail!.Items.OfType<TextItem>(), t => t.Text == "{[status]}"); // grup alanı sütun olmaz

        string content = ReportDocumentJson.Serialize(document);
        Assert.All(ReportDesigner.PlanNewReport(solution.Root, "Siparisler", orders, folder: null, content).Apply(), r => Assert.NotEqual(ChangeKind.Failed, r.Kind));
        Assert.Empty(ReportDesigner.Validate(solution.Root, Path.Combine(solution.Root, "src/Shop.Persistence/Reports/Siparisler.cfxreport")));
    }

    [Fact]
    public void Auto_report_totals_numbers_and_draws_booleans_as_check_boxes()
    {
        using TestSolution solution = Solution();
        ReportSourceModel lines = ReportDesigner.ReadSources(solution.Root).Single(s => s.Name == "lines");

        ReportDocument document = ReportAutoLayout.Build("Satirlar", lines, new ReportAutoOptions());

        Assert.Contains(document.ReportFooter!.Items.OfType<TextItem>(), t => t.Text == "{Sum([amount])}");
        Assert.Contains(document.Detail!.Items.OfType<CheckBoxItem>(), c => c.Checked == "[isGift]");
        Assert.Throws<GeneratorException>(() => ReportAutoLayout.Plan(lines, new ReportAutoOptions { Fields = ["nope"] }));
    }

    [Fact]
    public void Validation_reports_unknown_fields_and_sources()
    {
        using TestSolution solution = Solution();
        var document = new ReportDocument { DataSource = "orders", Detail = new ReportBand { Items = [new TextItem { Text = "{[nope]}" }] } };
        solution.Write("src/Shop.Persistence/Reports/Bozuk.cfxreport", ReportDocumentJson.Serialize(document));
        string file = Path.Combine(solution.Root, "src/Shop.Persistence/Reports/Bozuk.cfxreport");

        Assert.Contains(ReportDesigner.Validate(solution.Root, file), e => e.StartsWith("Detail.Items[0]:", StringComparison.Ordinal));

        document.DataSource = "missing";
        solution.Write("src/Shop.Persistence/Reports/Bozuk.cfxreport", ReportDocumentJson.Serialize(document));
        string error = Assert.Single(ReportDesigner.Validate(solution.Root, file));
        Assert.Contains("'missing' veri kaynağı bulunamadı", error, StringComparison.Ordinal);
        Assert.Contains("lines, orders", error, StringComparison.Ordinal);
    }

    [Fact]
    public void Preview_renders_fake_rows_with_linked_subreports()
    {
        using TestSolution solution = Solution();
        var lines = new ReportDocument
        {
            Name = "Kalemler",
            DataSource = "lines",
            Parameters = { new ReportParameter("orderId", ReportDataType.Number) },
            Filters = { ReportFilter.ForParameter("orderId", FilterOperator.Equal, "orderId") },
            Detail = new ReportBand { Height = 5, Items = [new TextItem { X = 5, Width = 100, Text = "kalem {[product]}" }] },
        };
        var orders = new ReportDocument
        {
            DataSource = "orders",
            Parameters = { new ReportParameter("from", ReportDataType.Date) },
            Detail = new ReportBand
            {
                Height = 6,
                Items = [new TextItem { Width = 100, Text = "#{[id]} {[customer]} {[status]}" }, new SubreportItem { Y = 6, Width = 150, ReportName = "Kalemler", Parameters = { ["orderId"] = "[id]" } }],
            },
        };
        solution.Write("src/Shop.Persistence/Reports/Kalemler.cfxreport", ReportDocumentJson.Serialize(lines));
        solution.Write("src/Shop.Persistence/Reports/Siparisler.cfxreport", ReportDocumentJson.Serialize(orders));
        string output = Path.Combine(solution.Root, "preview.html");

        ReportPreview preview = ReportDesigner.Preview(solution.Root, Path.Combine(solution.Root, "src/Shop.Persistence/Reports/Siparisler.cfxreport"),
            new ReportPreviewOptions { Count = 20, Output = output });

        Assert.Equal(20, preview.Rows);
        Assert.Contains(preview.Warnings, w => w.Contains("from", StringComparison.Ordinal)); // zorunlu parametreye örnek değer
        string html = File.ReadAllText(output);
        Assert.Contains("#1 ", html, StringComparison.Ordinal);
        Assert.Contains("kalem ", html, StringComparison.Ordinal); // ...Id alanları 1..N: alt rapor satır buldu
        Assert.Matches("Draft|Paid|Shipped", html);

        // Aynı tohum → aynı çıktı.
        string again = Path.Combine(solution.Root, "again.html");
        ReportDesigner.Preview(solution.Root, Path.Combine(solution.Root, "src/Shop.Persistence/Reports/Siparisler.cfxreport"), new ReportPreviewOptions { Count = 20, Output = again });
        Assert.Equal(html, File.ReadAllText(again));
    }

    [Fact]
    public void Preview_writes_excel_and_csv_and_warns_about_missing_fonts()
    {
        using TestSolution solution = Solution();
        var document = new ReportDocument
        {
            DataSource = "orders",
            Font = "Noto Sans",
            Detail = new ReportBand { Height = 6, Items = [new TextItem { Text = "{[status]}", Width = 40 }] },
        };
        solution.Write("src/Shop.Persistence/Reports/Liste.cfxreport", ReportDocumentJson.Serialize(document));
        string file = Path.Combine(solution.Root, "src/Shop.Persistence/Reports/Liste.cfxreport");

        ReportPreview xlsx = ReportDesigner.Preview(solution.Root, file, new ReportPreviewOptions { Count = 5, Format = "xlsx", Output = Path.Combine(solution.Root, "liste.xlsx") });
        ReportPreview csv = ReportDesigner.Preview(solution.Root, file, new ReportPreviewOptions { Count = 5, Format = "csv", Output = Path.Combine(solution.Root, "liste.csv") });

        Assert.Equal("PK", System.Text.Encoding.ASCII.GetString(File.ReadAllBytes(xlsx.Path), 0, 2)); // zip
        Assert.Equal(5, File.ReadAllLines(csv.Path).Count(l => l.Length > 0));
        Assert.Contains(csv.Warnings, w => w.Contains("Noto Sans", StringComparison.Ordinal));
        ReportPreview xls = ReportDesigner.Preview(solution.Root, file, new ReportPreviewOptions { Count = 5, Format = "xls", Output = Path.Combine(solution.Root, "liste.xls") });
        Assert.Equal("D0CF11E0", Convert.ToHexString(File.ReadAllBytes(xls.Path), 0, 4)); // Excel 97-2003 bileşik belge
        Assert.Throws<GeneratorException>(() => ReportDesigner.Preview(solution.Root, file, new ReportPreviewOptions { Format = "bmp" }));
    }

    [Fact]
    public void Inherited_reports_are_validated_and_previewed_merged()
    {
        using TestSolution solution = Solution();
        var baseReport = new ReportDocument
        {
            Name = "Temel",
            DataSource = "orders",
            PageHeader = new ReportBand { Height = 8, Items = [new TextItem { Name = "Antet", Text = "SIRKET ANTETI", Width = 80 }] },
            Detail = new ReportBand { Height = 6, Items = [new TextItem { Text = "{[customer]}", Width = 40 }] },
        };
        solution.Write("src/Shop.Persistence/Reports/Temel.cfxreport", ReportDocumentJson.Serialize(baseReport));
        solution.Write("src/Shop.Persistence/Reports/Fatura.cfxreport", ReportDocumentJson.Serialize(new ReportDocument { Name = "Fatura", BaseReport = "Temel", Title = "Fatura" }));
        string file = Path.Combine(solution.Root, "src/Shop.Persistence/Reports/Fatura.cfxreport");

        Assert.Empty(ReportDesigner.Validate(solution.Root, file)); // kaynak ve bantlar temelden
        ReportPreview preview = ReportDesigner.Preview(solution.Root, file, new ReportPreviewOptions { Count = 3, Output = Path.Combine(solution.Root, "fatura.html") });
        Assert.Contains("SIRKET ANTETI", File.ReadAllText(preview.Path), StringComparison.Ordinal);

        solution.Write("src/Shop.Persistence/Reports/Yetim.cfxreport", ReportDocumentJson.Serialize(new ReportDocument { Name = "Yetim", BaseReport = "Yok" }));
        Assert.Single(ReportDesigner.Validate(solution.Root, Path.Combine(solution.Root, "src/Shop.Persistence/Reports/Yetim.cfxreport")));
    }

    [Fact]
    public void Reports_are_listed_and_parameters_parsed()
    {
        using TestSolution solution = Solution();
        solution.Write("src/Shop.Persistence/Reports/A.cfxreport", ReportDocumentJson.Serialize(new ReportDocument { Title = "Başlık", DataSource = "orders" }));
        solution.Write("src/Shop.Persistence/Reports/Bad.cfxreport", "{ bozuk");

        IReadOnlyList<ReportFileModel> reports = ReportDesigner.ListReports(solution.Root);
        Assert.Equal(["A", "Bad"], reports.Select(r => r.Name));
        Assert.Equal(("Başlık", "orders"), (reports[0].Title, reports[0].DataSource));

        Dictionary<string, string> parameters = ReportDesigner.ParseParameters("from=2025-01-01; country = TR");
        Assert.Equal("TR", parameters["country"]);
        Assert.Throws<GeneratorException>(() => ReportDesigner.ParseParameters("oops"));
    }
}
