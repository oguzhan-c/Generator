using CanFx.Generator.Engine;

namespace CanFx.Generator.Tests;

public sealed class ReportSourceTests
{
    private const string Sale = """
        namespace Shop.Domain.Entities;

        public enum SaleStatus { Draft, Paid }

        public sealed class Sale : FullAuditedAggregateRoot<Guid>
        {
            private Sale() { }

            public string OrderNo { get; private set; } = "";
            public DateTime OrderDate { get; private set; }
            public int Quantity { get; private set; }
            public decimal UnitPrice { get; private set; }
            public string? Note { get; private set; }
            public SaleStatus Status { get; private set; }
        }
        """;

    [Fact]
    public void Row_type_and_source_registration_are_generated_at_the_template_marker()
    {
        using TestSolution solution = Solution(reporting: true);
        // Şablonun gerçek kayıt dosyası: işaret şablonda olmalı.
        solution.Write("src/Shop.Persistence/PersistenceServiceRegistration.cs", File.ReadAllText(Path.Combine(TemplateFolder(),
            "src", "CanAppTemplate.Persistence", "PersistenceServiceRegistration.cs")).Replace("CanAppTemplate", "Shop", StringComparison.Ordinal));
        SolutionLayout layout = SolutionLayout.Find(solution.Root);
        EntityModel sale = EntityReader.Read(layout, "Sale");

        ReportSourceDescription described = ReportSourceGenerator.Describe(layout, sale);
        Assert.Equal("sales", described.Name);
        Assert.Equal("Sales", described.DbSet);
        Assert.False(described.Exists);
        Assert.Contains(described.Fields, f => f.Property == "CreatedAt" && f.Included);

        IReadOnlyList<ChangeResult> results = ReportSourceGenerator.Plan(layout, sale, new ReportSourceGenerationOptions
        {
            Captions = new Dictionary<string, string> { ["OrderNo"] = "Sipariş \"no\"" },
            Report = "Satislar",
        }).Apply();
        Assert.DoesNotContain(results, r => r.Kind == ChangeKind.Failed);

        string row = solution.Read("src/Shop.Persistence/Reports/SaleReportRow.cs");
        Assert.Contains("namespace Shop.Persistence.Reports;", row, StringComparison.Ordinal);
        Assert.Contains("using Shop.Domain.Entities;", row, StringComparison.Ordinal); // enum
        Assert.Contains("[ReportSource(\"sales\", Caption = \"Sales\")]", row, StringComparison.Ordinal);
        Assert.Contains("[ReportField(Hidden = true)]", row, StringComparison.Ordinal);
        Assert.Contains("public Guid Id { get; init; }", row, StringComparison.Ordinal);
        Assert.Contains("[ReportField(Caption = \"Sipariş \\\"no\\\"\")]", row, StringComparison.Ordinal);
        Assert.Contains("public string OrderNo { get; init; } = string.Empty;", row, StringComparison.Ordinal);
        Assert.Contains("[ReportField(Format = \"N2\")]", row, StringComparison.Ordinal);
        Assert.Contains("public decimal UnitPrice { get; init; }", row, StringComparison.Ordinal);
        Assert.Contains("public string? Note { get; init; }", row, StringComparison.Ordinal);
        Assert.Contains("public DateTimeOffset CreatedAt { get; init; }", row, StringComparison.Ordinal);

        string registration = solution.Read("src/Shop.Persistence/PersistenceServiceRegistration.cs");
        Assert.Contains("reporting.AddSource(\"sales\", sp => sp.GetRequiredService<BaseDbContext>().Sales.AsNoTracking()", registration, StringComparison.Ordinal);
        Assert.Contains(".Select(e => new SaleReportRow { Id = e.Id, OrderNo = e.OrderNo, OrderDate = e.OrderDate, Quantity = e.Quantity, UnitPrice = e.UnitPrice, Note = e.Note, Status = e.Status, CreatedAt = e.CreatedAt }));", registration, StringComparison.Ordinal);
        Assert.Contains("using Shop.Persistence.Reports;", registration, StringComparison.Ordinal);
        Assert.True(registration.IndexOf("reporting.AddSource(\"sales\"", StringComparison.Ordinal) < registration.IndexOf("// " + ReportSourceGenerator.Marker, StringComparison.Ordinal));

        // Tasarımcı kaynağı okur (gizli Id hariç); rapor dosyası bu kaynaktan.
        ReportSourceModel source = Assert.Single(ReportDesigner.ReadSources(solution.Root), s => s.Name == "sales");
        Assert.DoesNotContain(source.Fields, f => f.Name == "id");
        Assert.Contains(source.Fields, f => f.Name == "orderNo" && f.Caption == "Sipariş \"no\"");
        Assert.True(solution.Exists("src/Shop.Persistence/Reports/Satislar.cfxreport"));
        Assert.Empty(ReportDesigner.Validate(solution.Root, solution.Path_("src/Shop.Persistence/Reports/Satislar.cfxreport")));

        // İkinci kez: dosya korunur, kayıt tekrar eklenmez.
        ReportSourceGenerator.Plan(layout, sale).Apply();
        string again = solution.Read("src/Shop.Persistence/PersistenceServiceRegistration.cs");
        Assert.Equal(1, Occurrences(again, "reporting.AddSource(\"sales\""));
        Assert.True(ReportSourceGenerator.Describe(layout, sale).Exists);
    }

    [Fact]
    public void Report_file_from_the_wizard_replaces_the_skeleton_and_is_validated()
    {
        using TestSolution solution = Solution(reporting: true);
        solution.Write("src/Shop.Persistence/PersistenceServiceRegistration.cs", File.ReadAllText(Path.Combine(TemplateFolder(),
            "src", "CanAppTemplate.Persistence", "PersistenceServiceRegistration.cs")).Replace("CanAppTemplate", "Shop", StringComparison.Ordinal));
        SolutionLayout layout = SolutionLayout.Find(solution.Root);
        EntityModel sale = EntityReader.Read(layout, "Sale");
        ReportSourceGenerator.Plan(layout, sale).Apply();

        // Sihirbazın raporu: iskelet yerine bu içerik yazılır, ad ve kaynak tamamlanır.
        ReportSourceModel source = Assert.Single(ReportDesigner.ReadSources(solution.Root), s => s.Name == "sales");
        CanFx.Reporting.Documents.ReportDocument wizard = ReportDesigner.NewReport("ignored", source);
        wizard.Name = null;
        wizard.DataSource = null;
        wizard.Title = "Sihirbaz raporu";
        solution.Write("wizard.json", CanFx.Reporting.Documents.ReportDocumentJson.Serialize(wizard));

        ReportSourceGenerator.Plan(layout, sale, new ReportSourceGenerationOptions { Report = "Ozet", ReportFile = solution.Path_("wizard.json") }).Apply();

        string path = solution.Path_("src/Shop.Persistence/Reports/Ozet.cfxreport");
        string text = File.ReadAllText(path);
        Assert.Contains("Sihirbaz raporu", text, StringComparison.Ordinal);
        Assert.Contains("\"sales\"", text, StringComparison.Ordinal);
        Assert.Empty(ReportDesigner.Validate(solution.Root, path));

        // Bozuk içerik yazılmaz: açık bir hata.
        solution.Write("broken.json", "{ not json");
        Assert.Throws<GeneratorException>(() => ReportSourceGenerator.Plan(layout, sale, new ReportSourceGenerationOptions { Report = "Bozuk", ReportFile = solution.Path_("broken.json") }));
    }

    [Fact]
    public void Older_projects_without_the_marker_get_it_after_the_reporting_setup()
    {
        using TestSolution solution = Solution(reporting: true);
        solution.Write("src/Shop.Persistence/PersistenceServiceRegistration.cs", """
            using Microsoft.Extensions.DependencyInjection;

            namespace Shop.Persistence;

            public static class PersistenceServiceRegistration
            {
                public static IServiceCollection AddPersistenceServices(this IServiceCollection services)
                {
                    CanReportingBuilder reporting = services.AddCanReporting()
                        .UseEntityFrameworkStore<BaseDbContext>()
                        .AddDocuments(typeof(PersistenceServiceRegistration).Assembly);

                    // canfxgen:repositories
                    return services;
                }
            }
            """);
        SolutionLayout layout = SolutionLayout.Find(solution.Root);
        EntityModel sale = EntityReader.Read(layout, "Sale");

        ReportSourceGenerator.Plan(layout, sale, new ReportSourceGenerationOptions { Name = "satislar", Fields = ["OrderNo", "Quantity"] }).Apply();

        string registration = solution.Read("src/Shop.Persistence/PersistenceServiceRegistration.cs");
        int setup = registration.IndexOf(".AddDocuments(", StringComparison.Ordinal);
        int marker = registration.IndexOf("        // " + ReportSourceGenerator.Marker, StringComparison.Ordinal);
        int source = registration.IndexOf("        reporting.AddSource(\"satislar\"", StringComparison.Ordinal);
        Assert.True(setup < source && source < marker, registration);
        Assert.Contains("new SaleReportRow { Id = e.Id, OrderNo = e.OrderNo, Quantity = e.Quantity }", registration, StringComparison.Ordinal);
        Assert.DoesNotContain("decimal UnitPrice", solution.Read("src/Shop.Persistence/Reports/SaleReportRow.cs"), StringComparison.Ordinal);
    }

    [Fact]
    public void Refuses_when_reporting_is_off_or_the_name_is_taken()
    {
        using TestSolution off = Solution(reporting: false);
        SolutionLayout offLayout = SolutionLayout.Find(off.Root);
        GeneratorException disabled = Assert.Throws<GeneratorException>(() => ReportSourceGenerator.Plan(offLayout, EntityReader.Read(offLayout, "Sale")));
        Assert.Contains("canfxgen add Reporting", disabled.Message, StringComparison.Ordinal);

        using TestSolution taken = Solution(reporting: true);
        taken.Write("src/Shop.Persistence/Reports/OrderRow.cs", """
            [ReportSource("sales")]
            public sealed record OrderRow(int Id);
            """);
        SolutionLayout layout = SolutionLayout.Find(taken.Root);
        GeneratorException duplicate = Assert.Throws<GeneratorException>(() => ReportSourceGenerator.Plan(layout, EntityReader.Read(layout, "Sale")));
        Assert.Contains("OrderRow", duplicate.Message, StringComparison.Ordinal);
    }

    [Fact]
    public void Entity_without_a_db_set_is_described_but_not_generated()
    {
        using TestSolution solution = Solution(reporting: true, crud: false);
        SolutionLayout layout = SolutionLayout.Find(solution.Root);
        EntityModel sale = EntityReader.Read(layout, "Sale");

        Assert.Null(ReportSourceGenerator.Describe(layout, sale).DbSet);
        Assert.Throws<GeneratorException>(() => ReportSourceGenerator.Plan(layout, sale));
    }

    [Fact]
    public void Relations_and_master_detail_come_from_the_foreign_keys_of_the_model()
    {
        using TestSolution solution = Solution(reporting: true);
        solution.Write("src/Shop.Persistence/PersistenceServiceRegistration.cs", File.ReadAllText(Path.Combine(TemplateFolder(),
            "src", "CanAppTemplate.Persistence", "PersistenceServiceRegistration.cs")).Replace("CanAppTemplate", "Shop", StringComparison.Ordinal));
        solution.Write("src/Shop.Domain/Entities/SaleLine.cs", """
            namespace Shop.Domain.Entities;

            public sealed class SaleLine : Entity<Guid>
            {
                private SaleLine() { }

                public Guid SaleId { get; private set; }
                public string Product { get; private set; } = "";
                public decimal Amount { get; private set; }
            }
            """);
        SolutionLayout layout = SolutionLayout.Find(solution.Root);
        EntityModel line = EntityReader.Read(layout, "SaleLine");
        CrudGenerator.Plan(layout, line).Apply();

        // İlişki yabancı anahtardan bulunur; ana entity'nin detayları da listelenir.
        ReportSourceDescription described = ReportSourceGenerator.Describe(layout, line);
        ReportSourceRelation relation = Assert.Single(described.Relations);
        Assert.Equal("Sale", relation.Navigation);
        Assert.Equal("Sale", relation.Entity);
        Assert.Equal("SaleId", relation.ForeignKey);
        Assert.Equal("OrderNo", relation.DisplayField);
        Assert.True(relation.Available);
        Assert.Contains("SaleLine", ReportSourceGenerator.Describe(layout, EntityReader.Read(layout, "Sale")).Details);

        var options = new ReportSourceGenerationOptions { Master = "Sale", Report = "SatisKalemleri" };
        Assert.Equal("saleOrderNo", ReportSourceGenerator.Describe(layout, line, options).GroupField);
        IReadOnlyList<ChangeResult> results = ReportSourceGenerator.Plan(layout, line, options).Apply();
        Assert.DoesNotContain(results, r => r.Kind == ChangeKind.Failed);

        string row = solution.Read("src/Shop.Persistence/Reports/SaleLineReportRow.cs");
        Assert.Contains("public string? SaleOrderNo { get; init; }", row, StringComparison.Ordinal);
        Assert.Contains("public DateTime? SaleOrderDate { get; init; }", row, StringComparison.Ordinal);

        string registration = solution.Read("src/Shop.Persistence/PersistenceServiceRegistration.cs");
        Assert.Contains("BaseDbContext db = sp.GetRequiredService<BaseDbContext>();", registration, StringComparison.Ordinal);
        Assert.Contains("SaleOrderNo = db.Sales.Where(r => r.Id == e.SaleId).Select(r => r.OrderNo).FirstOrDefault()", registration, StringComparison.Ordinal);
        Assert.Contains(".Where(r => r.Id == e.SaleId).Select(r => (DateTime?)r.OrderDate).FirstOrDefault()", registration, StringComparison.Ordinal);

        // Rapor ana kayda göre gruplu kurulur ve geçerlidir.
        string report = solution.Read("src/Shop.Persistence/Reports/SatisKalemleri.cfxreport");
        Assert.Contains("[saleOrderNo]", report, StringComparison.Ordinal);
        Assert.Empty(ReportDesigner.Validate(solution.Root, solution.Path_("src/Shop.Persistence/Reports/SatisKalemleri.cfxreport")));
    }

    private static TestSolution Solution(bool reporting, bool crud = true)
    {
        var solution = new TestSolution();
        solution.Write("canfx.json", $$"""{ "template": "canfx-monolith", "options": { "Reporting": {{(reporting ? "true" : "false")}} } }""");
        solution.Write("src/Shop.Domain/Entities/Sale.cs", Sale);
        if (crud)
        {
            SolutionLayout layout = SolutionLayout.Find(solution.Root);
            CrudGenerator.Plan(layout, EntityReader.Read(layout, "Sale")).Apply();
        }

        return solution;
    }

    private static int Occurrences(string text, string value)
    {
        int count = 0;
        for (int index = text.IndexOf(value, StringComparison.Ordinal); index >= 0; index = text.IndexOf(value, index + value.Length, StringComparison.Ordinal))
            count++;
        return count;
    }

    private static string TemplateFolder()
    {
        for (DirectoryInfo? dir = new(AppContext.BaseDirectory); dir is not null; dir = dir.Parent)
        {
            string candidate = Path.Combine(dir.FullName, "templates", "CanFx.Templates", "content", "monolith");
            if (Directory.Exists(candidate))
                return candidate;
        }

        throw new InvalidOperationException("Şablon klasörü bulunamadı.");
    }
}
