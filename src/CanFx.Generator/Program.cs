using System.Diagnostics;
using System.Reflection;
using System.Text.Json;
using System.Text.Json.Serialization;
using CanFx.Generator.Engine;
using CanFx.Generator;
using static CanFx.Generator.Prompts;

// canfxgen: CanFx çözümleri için kod üretici (nArchitecture'daki nArchGen'in karşılığı). Ayrıntı: canfxgen --help

var json = new JsonSerializerOptions(JsonSerializerDefaults.Web) { WriteIndented = true, Converters = { new JsonStringEnumConverter(JsonNamingPolicy.CamelCase) } };
Arguments arguments;

try
{
    arguments = Arguments.Parse(args);
    if (arguments.Json)
        Prompts.Interactive = false;

    string? command = arguments.Positional(0);
    if (arguments.Flag("version"))
        command = "version";
    if (arguments.Flag("help") && command is not ("generate" or "report" or "reports"))
        command = "help";

    return command switch
    {
        "new" => New(arguments),
        "generate" or "g" => Generate(arguments),
        "crud" => Crud(arguments, entityIndex: 1),
        "rate-limit" => RateLimit(arguments),
        "add" => Feature(arguments, enable: true),
        "remove" => Feature(arguments, enable: false),
        "enable" => Toggle(arguments, enable: true),
        "disable" => Toggle(arguments, enable: false),
        "mechanisms" => MechanismStatusCommand(arguments),
        "migration" or "migrations" => Migration(arguments),
        "database" or "db" => Database(arguments),
        "entities" => Entities(arguments),
        "features" => Features(arguments),
        "report" or "reports" => ReportCommand(arguments),
        "version" => Print(Version()),
        "help" or null => Print(Help()),
        _ => Fail($"Bilinmeyen komut: {command}\n\n{Help()}", arguments.Json),
    };
}
catch (GeneratorException exception)
{
    return Fail(exception.Message, args.Contains("--json"));
}
catch (CanFx.Reporting.ReportDefinitionException exception)
{
    // report validate/preview: rapor tanımı hatası (mesaj --lang dilinde)
    return Fail(exception.Message, args.Contains("--json"));
}

// ================================================================ new

int New(Arguments a)
{
    Banner();
    string name = a.Positional(1) ?? Text($"Proje {G("adı")}");
    if (string.IsNullOrWhiteSpace(name))
        throw new GeneratorException("Proje adı gerekli: canfxgen new MyShop");
    if (char.IsLower(name[0]))
    {
        // Namespace'ler C# geleneğine uysun: "test3" → "Test3" (proje ve klasör adı da buna göre).
        name = char.ToUpperInvariant(name[0]) + name[1..];
        Console.WriteLine(Dim($"Proje adı {name} olarak kullanılıyor."));
    }

    var templateArgs = new List<string> { "new", "canfx-monolith", "-n", name, "-o", a.Option("output") ?? name };

    if (a.PassThrough.Count == 0 && Interactive)
    {
        string idKey = Select($"Kimlik {G("anahtar tipi")} (kullanıcı, rol, yetki)?", ["guid", "int", "long"]);
        templateArgs.AddRange(["--IdKeyType", idKey]);

        (string Symbol, string Label, bool Default)[] options =
        [
            ("Otp", "Security: OTP (authenticator app)", true),
            ("EmailTwoFactor", "Security: 2FA (email code)", true),
            ("Passkey", "Security: Passkey (WebAuthn)", true),
            ("ExternalLogin", "Security: External login (Google, Microsoft, GitHub)", false),
            ("Captcha", "Security: Captcha (Turnstile, hCaptcha, reCAPTCHA)", false),
            ("MultiTenancy", "Tenancy: Multi-tenancy", false),
            ("Redis", "Infrastructure: Redis", false),
            ("EventBus", "Infrastructure: Event bus + outbox", false),
            ("Hangfire", "Infrastructure: Hangfire", false),
            ("FileStorage", "Infrastructure: File storage", false),
            ("Search", "Infrastructure: Search", false),
            ("Realtime", "Infrastructure: Realtime notifications (SignalR)", false),
            ("Sms", "Infrastructure: SMS", false),
            ("Resilience", "Infrastructure: Resilience (retry, circuit breaker)", false),
            ("AuditTrail", "Module: Audit trail", true),
            ("Settings", "Module: Settings", false),
            ("Reporting", "Module: Reporting", false),
            ("OpenTelemetry", "Infrastructure: OpenTelemetry", false),
            ("Kvkk", "Compliance: KVKK reminder", true),
            ("Postman", "Development: Postman sync", true),
        ];
        IReadOnlyList<string> chosen = MultiSelect($"Hangi {G("özellikler")}?", options.Select(o => (o.Label, o.Default)).ToList());
        foreach ((string symbol, string label, _) in options)
            templateArgs.AddRange([$"--{symbol}", chosen.Contains(label) ? "true" : "false"]);
    }

    templateArgs.AddRange(a.PassThrough);


    Console.WriteLine(Dim("dotnet " + string.Join(' ', templateArgs)));
    using Process process = Process.Start(new ProcessStartInfo("dotnet", templateArgs) { UseShellExecute = false })
        ?? throw new GeneratorException("dotnet çalıştırılamadı.");
    process.WaitForExit();
    if (process.ExitCode != 0)
        throw new GeneratorException("Şablon çalışmadı. Şablon kurulu mu? (dotnet new list canfx-monolith)");

    Console.WriteLine($"\n✅ {B(name)} oluşturuldu. Sıradaki adımlar:");
    Console.WriteLine($"   cd {a.Option("output") ?? name}");
    Console.WriteLine("   # entity'yi src/*.Domain/Entities altına yaz, sonra:");
    Console.WriteLine("   canfxgen generate crud <Entity>");
    return 0;
}

// ================================================================ generate

int Generate(Arguments a)
{
    string? what = a.Positional(1);
    if (what is null || a.Flag("help"))
        return Print(GenerateHelp());

    return what switch
    {
        "crud" => Crud(a, entityIndex: 2),
        "entity" => Entity(a),
        "fake-data" => FakeData(a),
        "report-source" => ReportSource(a),
        "seeder" => Fail("'generate seeder' kaldırıldı. Sahte veri: canfxgen generate fake-data <Entity>; kimlik verisi (rol, yetki, yönetici) Persistence/Seeding/IdentitySeed.cs'te.", a.Json),
        "command" => Request(a, isCommand: true),
        "query" => Request(a, isCommand: false),
        "dynamic-query" => DynamicQuery(a),
        _ => Fail($"Bilinmeyen üretim: {what}\n\n{GenerateHelp()}", a.Json),
    };
}

int Crud(Arguments a, int entityIndex)
{
    Banner();
    (SolutionLayout layout, EntityModel entity) = SelectEntity(a, entityIndex);

    (bool caching, bool logging, bool transaction, bool secured, bool dynamic) = Mechanisms(a, includeTransaction: true, includeDynamic: true);
    var options = new CrudOptions
    {
        Plural = a.Option("plural"),
        Caching = caching,
        Logging = logging,
        Transaction = transaction,
        Secured = secured,
        DynamicQuery = dynamic,
    };

    IReadOnlyList<ChangeResult> results = CrudGenerator.Plan(layout, entity, options).Apply();
    bool createTodo = entity.Factory is null && !entity.HasPublicConstructor;
    bool updateTodo = entity.Update is null && !entity.ScalarProperties.Where(p => p.Name != "Id").All(p => p.HasPublicSetter);

    var warnings = new List<string>();
    if (createTodo)
        warnings.Add($"{entity.Name}'de 'Create(...)' fabrika metodu ya da public constructor yok; oluşturma handler'ında TODO bırakıldı.");
    if (updateTodo)
        warnings.Add($"{entity.Name}'de 'Update(...)' metodu ya da public setter'lar yok; güncelleme handler'ında TODO bırakıldı.");

    return Report(a, layout, results, $"{entity.Name} ({entity.Namespace}, Id: {entity.IdType})", warnings, new
    {
        entity.Name,
        entity.Namespace,
        entity.IdType,
        entity.FilePath,
        HasFactory = !createTodo,
        HasUpdate = !updateTodo,
        CreateTodo = createTodo,
        UpdateTodo = updateTodo,
    });
}

int DynamicQuery(Arguments a)
{
    Banner();
    (SolutionLayout layout, EntityModel entity) = SelectEntity(a, 2);
    IReadOnlyList<ChangeResult> results = CrudGenerator
        .PlanDynamicQuery(layout, entity, new CrudOptions { Plural = a.Option("plural"), Secured = !a.Flag("no-secured") })
        .Apply();
    return Report(a, layout, results, $"{entity.Name}: GetListByDynamic", [], new { entity.Name });
}

int Entity(Arguments a)
{
    Banner();
    SolutionLayout layout = Layout(a);
    string name = a.Positional(2) ?? Text($"Yeni {G("entity")} adı (tekil, ör. Brand)");
    if (string.IsNullOrWhiteSpace(name))
        throw new GeneratorException("Entity adı gerekli: canfxgen generate entity Brand");

    string? folder = a.Option("folder") is { Length: > 0 } f ? Path.GetFullPath(f) : null;
    GenerationPlan plan = EntityGenerator.Plan(layout, name, folder, a.Option("id") ?? "Guid");
    IReadOnlyList<ChangeResult> results = plan.Apply();
    return Report(a, layout, results, $"{Names.Pascal(name)} (entity)", ["Taban sınıfı dosyadaki yorumlardan seç, alanları ekle; sonra: canfxgen generate crud " + Names.Pascal(name)], new { Name = Names.Pascal(name) });
}

int FakeData(Arguments a)
{
    if (a.Flag("kinds-list"))
    {
        if (a.Json)
            Console.WriteLine(JsonSerializer.Serialize(new { ok = true, kinds = CanFx.FakeData.FakeKinds.All }, json));
        else
            foreach (CanFx.FakeData.FakeKindInfo kind in CanFx.FakeData.FakeKinds.All)
                Console.WriteLine($"  {kind.Usage,-30} {kind.Description} (ör. {kind.Example})");
        return 0;
    }

    if (!a.Json)
        Banner();
    (SolutionLayout layout, EntityModel entity) = SelectEntity(a, 2);

    if (a.Flag("remove"))
    {
        GenerationPlan removal = FakeDataGenerator.Remove(layout, entity);
        string[] next = ["Migration ekle: canfxgen migration add Remove" + entity.Name + "FakeData"];
        if (a.Flag("preview") || a.Flag("dry-run"))
            return PrintPreview(a, layout, removal, $"{entity.Name}: sahte veri kaldırılıyor", next);
        return Report(a, layout, removal.Apply(), $"{entity.Name}: sahte veri kaldırıldı", next, new { entity.Name });
    }

    var options = new FakeDataOptions
    {
        Count = a.Option("count") is { } c ? int.TryParse(c, out int count) && count > 0 ? count : throw new GeneratorException($"--count pozitif bir sayı olmalı: {c}") : null,
        Seed = a.Option("seed") is { } sd ? ulong.TryParse(sd, out ulong seed) ? seed : throw new GeneratorException($"--seed pozitif bir tam sayı olmalı: {sd}") : null,
        StartId = a.Option("start-id") is { } st ? long.TryParse(st, out long start) && start > 0 ? start : throw new GeneratorException($"--start-id pozitif bir sayı olmalı: {st}") : FakeDataGenerator.DefaultStartId,
        Kinds = a.Option("kinds") is { } kinds ? FakeDataGenerator.ParseKinds(kinds) : null,
        Plural = a.Option("plural"),
    };

    // IDE diyaloğu: alanlar, türler ve verilen ayarlarla önizleme kayıtları.
    if (a.Flag("describe"))
    {
        FakeDataDescription description = FakeDataGenerator.Describe(layout, entity, options);
        Console.WriteLine(JsonSerializer.Serialize(new { ok = true, solution = layout.Root, fakeData = description }, json));
        return 0;
    }

    FakeDataDescription state = FakeDataGenerator.Describe(layout, entity, options, previewCount: 0);
    GenerationPlan plan = FakeDataGenerator.Plan(layout, entity, options);
    string title = $"{entity.Name}: {state.Count} sahte kayıt (tohum {state.Seed})";
    string[] warnings = [.. state.Warnings, "Migration ekle: canfxgen migration add Add" + entity.Name + "FakeData. HasData her ortama gider; yayından önce --remove."];
    if (a.Flag("preview") || a.Flag("dry-run"))
        return PrintPreview(a, layout, plan, title, warnings);
    return Report(a, layout, plan.Apply(force: true), title, warnings, new { entity.Name, state.Count, state.Seed });
}

// ================================================================ generate report-source

int ReportSource(Arguments a)
{
    if (!a.Json)
        Banner();
    (SolutionLayout layout, EntityModel entity) = SelectEntity(a, 2);
    var options = new ReportSourceGenerationOptions
    {
        Name = a.Option("name"),
        Caption = a.Option("caption"),
        Fields = a.Option("fields") is { } fields ? fields.Split(',', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries) : null,
        Captions = a.Option("captions") is { } captions ? FakeDataGenerator.ParseKinds(captions) : null,
        Report = a.Option("report"),
        ReportFile = a.Option("report-file"),
        Plural = a.Option("plural"),
        Relations = a.Option("relations") is { } relations ? relations.Split(',', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries) : null,
        Master = a.Option("master"),
    };

    // IDE diyaloğu: önerilen ad, alanlar, raporlamanın açık olup olmadığı.
    if (a.Flag("describe"))
    {
        ReportSourceDescription description = ReportSourceGenerator.Describe(layout, entity, options);
        return PrintJson(new { ok = true, solution = layout.Root, reportingEnabled = ReportSourceGenerator.IsReportingEnabled(layout), reportSource = description });
    }

    GenerationPlan plan = ReportSourceGenerator.Plan(layout, entity, options);
    ReportSourceDescription state = ReportSourceGenerator.Describe(layout, entity, options);
    string title = $"{entity.Name}: \"{state.Name}\" rapor kaynağı";
    string next = options.Report is { Length: > 0 }
        ? $"Rapor: Reports/{options.Report}.cfxreport (Rider'da Designer → Report Wizard)."
        : $"Rapor oluştur: canfxgen report new <Ad> --source {state.Name}";
    string[] warnings = [.. state.Warnings, next, "Uygulamayı yeniden başlat: kaynak GET /api/reporting/sources listesinde görünür."];
    if (a.Flag("preview") || a.Flag("dry-run"))
        return PrintPreview(a, layout, plan, title, warnings);
    return Report(a, layout, plan.Apply(), title, warnings, new { entity.Name, Source = state.Name });
}

// ================================================================ report (Rider rapor tasarımcısı)

int ReportCommand(Arguments a)
{
    if (a.Flag("help") || a.Positional(1) is null)
        return Print(ReportHelp());

    // Mesajların dili: Rider eklentisi IDE'nin dilini verir (--lang en); yoksa makinenin dili.
    if (a.Option("lang") is { Length: > 0 } lang)
        System.Globalization.CultureInfo.CurrentUICulture = System.Globalization.CultureInfo.GetCultureInfo(lang);

    string? sub = a.Positional(1);
    string start = a.Option("project") ?? (a.Positional(2) is { } target && File.Exists(target) ? target : Directory.GetCurrentDirectory());
    string root = ReportDesigner.FindRoot(start);
    switch (sub)
    {
        case "schema" or "sources":
        {
            IReadOnlyList<ReportSourceModel> sources = ReportDesigner.ReadSources(root);
            if (a.Json)
                return PrintJson(new { ok = true, root, sources });
            if (sources.Count == 0)
                Console.WriteLine("[ReportSource(\"ad\")] ile işaretli tip yok.");
            foreach (ReportSourceModel source in sources)
            {
                Console.WriteLine($"{B(source.Name)} ({source.TypeName}){(source.Caption is null ? string.Empty : " " + source.Caption)}");
                foreach (ReportFieldModel field in source.Fields)
                    Console.WriteLine($"   {field.Name,-24} {field.Type.ToString().ToLowerInvariant(),-8} {Dim(field.Caption ?? string.Empty)}");
            }

            return 0;
        }

        case "list":
        {
            IReadOnlyList<ReportFileModel> reports = ReportDesigner.ListReports(root);
            if (a.Json)
                return PrintJson(new { ok = true, root, reports });
            foreach (ReportFileModel report in reports)
                Console.WriteLine($"{B(report.Name),-30} {report.DataSource,-16} {Dim(Path.GetRelativePath(root, report.Path))}");
            return 0;
        }

        case "functions":
        {
            IReadOnlyList<CanFx.Reporting.ReportFunctionInfo> functions = CanFx.Reporting.ReportExpression.BuiltInFunctions;
            if (a.Json)
                return PrintJson(new { ok = true, functions });
            foreach (CanFx.Reporting.ReportFunctionInfo function in functions)
                Console.WriteLine($"   {function.Signature,-40} {Dim(function.Description)}");
            return 0;
        }

        case "new":
        {
            string name = a.Positional(2) ?? throw new GeneratorException("Rapor adı gerekli: canfxgen report new Satislar --source sales");
            IReadOnlyList<ReportSourceModel> sources = ReportDesigner.ReadSources(root);
            if (sources.Count == 0)
                throw new GeneratorException("[ReportSource(\"ad\")] ile işaretli veri kaynağı yok. Satır tipini işaretleyip tekrar dene.");
            string sourceName = a.Option("source") ?? (sources.Count == 1 ? sources[0].Name : Select($"Hangi {G("veri kaynağı")}?", sources.Select(s => s.Name).ToList()));
            ReportSourceModel source = sources.FirstOrDefault(s => string.Equals(s.Name, sourceName, StringComparison.OrdinalIgnoreCase))
                ?? throw new GeneratorException($"'{sourceName}' veri kaynağı yok. Kaynaklar: {string.Join(", ", sources.Select(s => s.Name))}.");

            GenerationPlan plan = ReportDesigner.PlanNewReport(root, name, source, a.Option("folder"));
            string[] next = ["Raporları kaydet: services.AddCanReporting()...AddDocuments(typeof(<raporların projesindeki bir tip>).Assembly)"];
            if (a.Flag("preview") || a.Flag("dry-run"))
                return ReportPreviewPlan(a, root, plan, $"{name} raporu ({source.Name})", next);
            IReadOnlyList<ChangeResult> results = plan.Apply(force: a.Flag("force"));
            return ReportChanges(a, root, results, $"{name} raporu ({source.Name})", next);
        }

        case "auto":
        {
            IReadOnlyList<ReportSourceModel> sources = ReportDesigner.ReadSources(root);
            if (sources.Count == 0)
                throw new GeneratorException("[ReportSource(\"ad\")] ile işaretli veri kaynağı yok. Satır tipini işaretleyip tekrar dene.");
            string sourceName = a.Option("source") ?? (sources.Count == 1 ? sources[0].Name : Select($"Hangi {G("veri kaynağı")}?", sources.Select(s => s.Name).ToList()));
            ReportSourceModel source = sources.FirstOrDefault(s => string.Equals(s.Name, sourceName, StringComparison.OrdinalIgnoreCase))
                ?? throw new GeneratorException($"'{sourceName}' veri kaynağı yok. Kaynaklar: {string.Join(", ", sources.Select(s => s.Name))}.");
            string name = a.Positional(2) ?? source.Caption ?? source.Name;
            var options = new ReportAutoOptions
            {
                Title = a.Option("title"),
                Fields = NameList(a.Option("fields")),
                Groups = NameList(a.Option("groups")),
                Totals = !a.Flag("no-totals"),
                Orientation = a.Option("orientation")?.ToLowerInvariant() switch
                {
                    null or "auto" => null,
                    "portrait" => CanFx.Reporting.Documents.PageOrientation.Portrait,
                    "landscape" => CanFx.Reporting.Documents.PageOrientation.Landscape,
                    string other => throw new GeneratorException($"--orientation portrait, landscape ya da auto olabilir ('{other}' değil)."),
                },
            };
            ReportAutoPlan layout = ReportAutoLayout.Plan(source, options);
            string content = CanFx.Reporting.Documents.ReportDocumentJson.Serialize(ReportAutoLayout.Build(name, source, options));

            // --print: dosya yazılmaz; rapor ve algoritmanın kararı döner (tasarımcıdaki sihirbaz bunu kullanır).
            if (a.Flag("print"))
            {
                if (a.Json)
                    return PrintJson(new { ok = true, root, source = source.Name, layout, report = content });
                Console.WriteLine(content);
                return 0;
            }

            GenerationPlan plan = ReportDesigner.PlanNewReport(root, name, source, a.Option("folder"), content);
            string[] next = layout.Skipped.Count == 0 ? [] : [$"Sayfaya sığmayan alanlar çıkarıldı: {string.Join(", ", layout.Skipped)}"];
            if (a.Flag("preview") || a.Flag("dry-run"))
                return ReportPreviewPlan(a, root, plan, $"{name} raporu ({source.Name})", next);
            IReadOnlyList<ChangeResult> results = plan.Apply(force: a.Flag("force"));
            return ReportChanges(a, root, results, $"{name} raporu ({source.Name})", next);
        }

        case "validate":
        {
            string file = ReportFile(a);
            IReadOnlyList<string> errors = ReportDesigner.Validate(root, file);
            if (a.Json)
                return PrintJson(new { ok = true, file, valid = errors.Count == 0, errors });
            if (errors.Count == 0)
                Console.WriteLine($"✅ {Path.GetFileName(file)}: hata yok.");
            foreach (string error in errors)
                Console.WriteLine(Warn("❌ " + error));
            return errors.Count == 0 ? 0 : 1;
        }

        case "preview":
        {
            string file = ReportFile(a);
            string format = a.Option("format") ?? "html";
            if (format is not ("html" or "pdf" or "xlsx" or "xls" or "csv" or "docx" or "rtf" or "mht" or "txt" or "text"))
                throw new GeneratorException($"--format html, pdf, xlsx, xls, csv, docx, rtf, mht ya da txt olmalı: {format}");
            var options = new ReportPreviewOptions
            {
                Count = a.Option("count") is { } c ? int.TryParse(c, out int count) && count >= 0 ? count : throw new GeneratorException($"--count sıfır ya da pozitif olmalı: {c}") : 50,
                Seed = a.Option("seed") is { } sd ? ulong.TryParse(sd, out ulong seed) ? seed : throw new GeneratorException($"--seed pozitif bir tam sayı olmalı: {sd}") : CanFx.FakeData.Fake.DefaultSeed,
                Format = format,
                Fonts = a.Option("fonts"),
                DownloadFonts = a.Flag("download-fonts"),
                FontCache = a.Option("font-cache"),
                Culture = a.Option("culture"),
                Output = a.Option("output"),
                Parameters = ReportDesigner.ParseParameters(a.Option("params")),
            };
            ReportPreview preview = ReportDesigner.Preview(root, file, options);
            if (a.Json)
                return PrintJson(new { ok = true, preview.Path, preview.Pages, preview.Rows, preview.Warnings });
            Console.WriteLine($"✅ {preview.Path} ({preview.Pages} sayfa, {preview.Rows} satır)");
            foreach (string warning in preview.Warnings)
                Console.WriteLine(Warn("⚠ " + warning));
            return 0;
        }

        case "fonts":
        {
            // Google Fonts: liste (--search) ya da indirme (--install <aile>); önbellek --font-cache.
            if (a.Option("install") is { Length: > 0 } family)
            {
                bool installed = ReportDesigner.InstallGoogleFont(family, a.Option("font-cache"));
                if (a.Json)
                    return PrintJson(new { ok = installed, family, error = installed ? null : $"'{family}' Google Fonts'ta yok ya da indirilemedi." });
                Console.WriteLine(installed ? $"✅ {family} indirildi." : Warn($"❌ '{family}' Google Fonts'ta yok ya da indirilemedi."));
                return installed ? 0 : 1;
            }

            IReadOnlyList<CanFx.Reporting.Documents.ReportFontFamilyInfo> families = ReportDesigner.GoogleFonts(a.Option("search"), a.Option("font-cache"));
            if (a.Json)
                return PrintJson(new { ok = true, families = families.Select(f => new { f.Family, f.Category, f.Installed, f.Variants }) });
            foreach (CanFx.Reporting.Documents.ReportFontFamilyInfo font in families.Take(200))
                Console.WriteLine($"   {font.Family,-36} {Dim(font.Category)}{(font.Installed ? "  ✓" : string.Empty)}");
            if (families.Count > 200)
                Console.WriteLine(Dim($"   … {families.Count - 200} aile daha (--search ile daraltın)"));
            return 0;
        }

        default:
            return Fail($"Bilinmeyen rapor komutu: {sub}\n\n{ReportHelp()}", a.Json);
    }

    string ReportFile(Arguments args)
    {
        string file = args.Positional(2) ?? throw new GeneratorException("Rapor dosyası gerekli: canfxgen report validate Reports/Satislar.cfxreport");
        return File.Exists(file) ? Path.GetFullPath(file) : throw new GeneratorException($"Dosya bulunamadı: {file}");
    }
}

int PrintJson(object value)
{
    Console.WriteLine(JsonSerializer.Serialize(value, json));
    return 0;
}

int ReportChanges(Arguments a, string root, IReadOnlyList<ChangeResult> results, string title, IReadOnlyList<string> warnings)
{
    bool failed = results.Any(r => r.Kind == ChangeKind.Failed);
    if (a.Json)
    {
        Console.WriteLine(JsonSerializer.Serialize(new { ok = !failed, solution = root, warnings, changes = results }, json));
        return failed ? 1 : 0;
    }

    Console.WriteLine(title);
    foreach (ChangeResult result in results)
        Console.WriteLine($"   {result.Kind,-11} {B(Path.GetRelativePath(root, result.Path))}{(result.Note is null ? string.Empty : Dim($"  ({result.Note})"))}");
    foreach (string warning in warnings)
        Console.WriteLine(Warn("⚠ " + warning));
    return failed ? 1 : 0;
}

int ReportPreviewPlan(Arguments a, string root, GenerationPlan plan, string title, IReadOnlyList<string> warnings)
{
    IReadOnlyList<FilePreview> previews = plan.Preview(a.Flag("force"));
    if (a.Json)
    {
        Console.WriteLine(JsonSerializer.Serialize(new { ok = true, solution = root, title, warnings, preview = previews }, json));
        return 0;
    }

    Console.WriteLine(title);
    foreach (FilePreview preview in previews)
        Console.WriteLine($"   {preview.Kind,-11} {B(Path.GetRelativePath(root, preview.Path))}");
    return 0;
}

// ================================================================ enable / disable

int Toggle(Arguments a, bool enable)
{
    if (!a.Json)
        Banner();
    SolutionLayout layout = Layout(a);

    var mechanisms = new List<Mechanism>();
    string? target = null;
    for (int i = 1; a.Positional(i) is { } word; i++)
    {
        if (MechanismEditor.Parse(word) is { } mechanism)
            mechanisms.Add(mechanism);
        else if (target is null)
            target = word;
        else
            throw new GeneratorException($"Fazla argüman: {word}");
    }

    foreach ((string flag, Mechanism mechanism) in new[] { ("caching", Mechanism.Caching), ("logging", Mechanism.Logging), ("transaction", Mechanism.Transaction), ("secured", Mechanism.Secured), ("dynamic-query", Mechanism.DynamicQuery) })
    {
        if (a.Flag(flag))
            mechanisms.Add(mechanism);
    }

    string verb = enable ? "açılacak" : "kapatılacak";
    if (mechanisms.Count == 0)
    {
        IReadOnlyList<string> chosen = MultiSelect($"Hangi {G("mekanizmalar")} {verb}?", [("caching", false), ("logging", false), ("transaction", false), ("secured", false), ("dynamic-query", false)]);
        mechanisms.AddRange(chosen.Select(c => MechanismEditor.Parse(c)!.Value));
        if (mechanisms.Count == 0)
            throw new GeneratorException("Mekanizma gerekli: canfxgen " + (enable ? "enable" : "disable") + " caching Brand");
    }

    target ??= Text($"Hedef: {G("istek")} (CreateBrandCommand), {G("özellik")} (Brands) ya da {G("entity")} (Brand)");
    var warnings = new List<string>();
    GenerationPlan plan = MechanismEditor.Plan(layout, target, mechanisms, enable, warnings);
    string title = $"{target}: {string.Join(", ", mechanisms.Distinct().Select(MechanismEditor.Name))} {(enable ? "açıldı" : "kapatıldı")}";

    if (a.Flag("preview") || a.Flag("dry-run"))
        return PrintPreview(a, layout, plan, title, warnings);

    return Report(a, layout, plan.Apply(), title, warnings, new { Target = target, Enable = enable, Mechanisms = mechanisms.Distinct() });
}

int MechanismStatusCommand(Arguments a)
{
    SolutionLayout layout = Layout(a);
    string target = a.Positional(1) ?? throw new GeneratorException("Hedef gerekli: canfxgen mechanisms Brand (istek, özellik, entity ya da dosya yolu).");
    MechanismReport report = MechanismEditor.Status(layout, target);
    if (a.Json)
    {
        Console.WriteLine(JsonSerializer.Serialize(new
        {
            ok = true,
            solution = layout.Root,
            target = report.Target,
            singleRequest = report.SingleRequest,
            requests = report.Requests,
            mechanisms = report.Mechanisms.Select(m => new { name = MechanismEditor.CliName(m.Mechanism), enabled = m.Enabled, total = m.Total }),
        }, json));
        return 0;
    }

    Console.WriteLine($"{report.Target} ({report.Requests} istek)");
    foreach (MechanismStatus m in report.Mechanisms)
    {
        string state = m.Total == 0 ? "geçerli değil" : m.Enabled == 0 ? "kapalı" : m.Enabled == m.Total ? "açık" : $"karışık ({m.Enabled}/{m.Total})";
        Console.WriteLine($"  {MechanismEditor.CliName(m.Mechanism),-15} {state}");
    }

    return 0;
}

// ================================================================ database

int Database(Arguments a)
{
    SolutionLayout layout = Layout(a);
    DatabaseProvider current = DatabaseSelector.Current(layout);
    if (a.Positional(1) is not { } name)
    {
        if (a.Json)
        {
            Console.WriteLine(JsonSerializer.Serialize(new { ok = true, solution = layout.Root, provider = DatabaseSelector.CliName(current) }, json));
            return 0;
        }

        Console.WriteLine(current switch
        {
            DatabaseProvider.PostgreSql => "PostgreSQL",
            DatabaseProvider.SqlServer => "SQL Server",
            DatabaseProvider.Custom => "Elle ayarlanmış başka bir sağlayıcı",
            _ => "Seçilmedi (canfxgen database postgres | sqlserver; ya da elle: PersistenceServiceRegistration.cs → \"Veritabanı\")",
        });
        return 0;
    }

    DatabaseProvider provider = DatabaseSelector.Parse(name)
        ?? throw new GeneratorException($"Bilinmeyen veritabanı: {name} (postgres | sqlserver). Başka bir veritabanını elle ayarla: PersistenceServiceRegistration.cs → \"Veritabanı\".");
    var warnings = new List<string>();
    GenerationPlan plan = DatabaseSelector.Plan(layout, provider, warnings);
    string title = $"Veritabanı: {DatabaseSelector.CliName(provider)}";
    if (current != DatabaseProvider.None && current != provider)
        warnings.Add("Sağlayıcı değişti: var olan migration'lar eski sağlayıcıya göre; Migrations klasörünü silip yeni bir ilk migration ekle.");
    if (a.Flag("preview") || a.Flag("dry-run"))
        return PrintPreview(a, layout, plan, title, warnings);
    return Report(a, layout, plan.Apply(), title, warnings, new { Provider = DatabaseSelector.CliName(provider) });
}

// ================================================================ migration

int Migration(Arguments a)
{
    SolutionLayout layout = Layout(a);
    string action = a.Positional(1) ?? throw new GeneratorException("Ne yapılacak: canfxgen migration add <Ad> | remove | list | update [<Migration>]");
    string persistence = Path.Combine(layout.Persistence, Path.GetFileName(layout.Persistence) + ".csproj");
    string webApi = Path.Combine(layout.WebApi, Path.GetFileName(layout.WebApi) + ".csproj");
    string[] projects = ["--project", persistence, "--startup-project", webApi];
    string migrations = Path.Combine(layout.Persistence, "Migrations");
    var warnings = new List<string>();
    var results = new List<ChangeResult>();

    // dotnet-ef projenin sabitlediği sürümle (.config/dotnet-tools.json); yoksa genel kurulum kullanılır.
    if (File.Exists(Path.Combine(layout.Root, ".config", "dotnet-tools.json")))
        RunDotnet(layout.Root, ["tool", "restore"], quiet: true);

    switch (action)
    {
        case "add":
        {
            string name = a.Positional(2) ?? throw new GeneratorException("Migration adı gerekli: canfxgen migration add Initial");
            if (!System.Text.RegularExpressions.Regex.IsMatch(name, "^[A-Za-z_][A-Za-z0-9_]*$"))
                throw new GeneratorException($"Migration adı harf, rakam ve '_' olmalı (ör. AddBrandCode): {name}");
            HashSet<string> before = Directory.Exists(migrations) ? Directory.EnumerateFiles(migrations, "*.cs").ToHashSet() : [];
            Ef(["migrations", "add", name, .. projects]);
            results.AddRange(Directory.EnumerateFiles(migrations, "*.cs").Where(f => !before.Contains(f)).Order()
                .Select(f => new ChangeResult(f, ChangeKind.Created, null)));

            // İlk migration: Development açılışı Recreate'ten Migrate'e (veri korunur).
            if (a.Option("startup-mode") is { } mode)
            {
                string settings = Path.Combine(layout.WebApi, "appsettings.Development.json");
                string text = File.ReadAllText(settings);
                string updated = System.Text.RegularExpressions.Regex.Replace(text, "\"StartupMode\"\\s*:\\s*\"\\w+\"", $"\"StartupMode\": \"{mode}\"");
                if (updated != text)
                {
                    File.WriteAllText(settings, updated);
                    results.Add(new ChangeResult(settings, ChangeKind.Updated, $"Database:StartupMode = {mode}"));
                }
            }

            break;
        }
        case "remove":
        {
            HashSet<string> before = Directory.Exists(migrations) ? Directory.EnumerateFiles(migrations, "*.cs").ToHashSet() : [];
            Ef(["migrations", "remove", .. projects, .. a.Flag("force") ? new[] { "--force" } : []]);
            HashSet<string> after = Directory.Exists(migrations) ? Directory.EnumerateFiles(migrations, "*.cs").ToHashSet() : [];
            results.AddRange(before.Where(f => !after.Contains(f)).Order().Select(f => new ChangeResult(f, ChangeKind.Deleted, null)));
            results.AddRange(after.Where(f => f.EndsWith("ModelSnapshot.cs", StringComparison.Ordinal)).Select(f => new ChangeResult(f, ChangeKind.Updated, null)));
            break;
        }
        case "list":
        {
            string output = Ef(["migrations", "list", .. projects, "--no-connect"]);
            List<string> names = output.Split('\n').Select(l => l.Trim()).Where(l => System.Text.RegularExpressions.Regex.IsMatch(l, "^\\d{14}_\\w+")).ToList();
            if (a.Json)
            {
                Console.WriteLine(JsonSerializer.Serialize(new { ok = true, solution = layout.Root, migrations = names }, json));
                return 0;
            }

            Console.WriteLine(names.Count == 0 ? "Migration yok." : string.Join('\n', names));
            return 0;
        }
        case "update":
        {
            string[] target = a.Positional(2) is { } t ? [t] : [];
            Ef(["database", "update", .. target, .. projects]);
            warnings.Add("Veritabanı güncellendi" + (target.Length > 0 ? $" ({target[0]})." : " (son migration)."));
            break;
        }
        default:
            throw new GeneratorException($"Bilinmeyen işlem: {action} (add | remove | list | update)");
    }

    return Report(a, layout, results, $"migration {action}", warnings, new { Action = action });

    string Ef(string[] arguments)
    {
        (int exit, string output) = RunDotnet(layout.Root, ["ef", .. arguments, "--no-color"], quiet: true); // hata metni aşağıda bir kez yazılır
        string tail = string.Join('\n', output.Split('\n').Select(l => l.TrimEnd()).Where(l => l.Length > 0).TakeLast(15));
        if (exit != 0)
        {
            string hint = output.Contains("dotnet-ef", StringComparison.Ordinal) && output.Contains("not found", StringComparison.OrdinalIgnoreCase)
                ? "\ndotnet-ef kurulu değil: dotnet tool install -g dotnet-ef (ya da çözüm klasöründe dotnet tool restore)."
                : output.Contains("Failed to connect", StringComparison.OrdinalIgnoreCase) || output.Contains("Connection refused", StringComparison.OrdinalIgnoreCase)
                  || output.Contains("network-related or instance-specific", StringComparison.OrdinalIgnoreCase)
                    ? "\nVeritabanına bağlanılamadı: uygulamayı bir kez çalıştır (DevServices veritabanını başlatır) ya da docker compose up -d."
                    : string.Empty;
            throw new GeneratorException($"dotnet ef {string.Join(' ', arguments.Take(2))} başarısız:\n{tail}{hint}");
        }

        if (!a.Json)
            Console.WriteLine(tail);
        return output;
    }
}

static (int ExitCode, string Output) RunDotnet(string directory, string[] arguments, bool quiet)
{
    var info = new ProcessStartInfo("dotnet") { WorkingDirectory = directory, RedirectStandardOutput = true, RedirectStandardError = true, UseShellExecute = false };
    foreach (string argument in arguments)
        info.ArgumentList.Add(argument);
    using Process process = Process.Start(info) ?? throw new GeneratorException("dotnet çalıştırılamadı.");
    Task<string> output = process.StandardOutput.ReadToEndAsync();
    Task<string> error = process.StandardError.ReadToEndAsync();
    process.WaitForExit();
    string text = output.Result + error.Result;
    if (!quiet && process.ExitCode != 0)
        Console.Error.WriteLine(text);
    return (process.ExitCode, text);
}

// ================================================================ add / remove feature

int Feature(Arguments a, bool enable)
{
    if (!a.Json)
        Banner();
    SolutionLayout layout = Layout(a);
    int index = a.Positional(1) is "feature" or "features" ? 2 : 1;
    string name = a.Positional(index) ?? Select($"Hangi {G("özellik")} {(enable ? "eklenecek" : "çıkarılacak")}?", FeaturePatcher.Supported.Select(f => f.ToLowerInvariant()).ToList());
    string feature = FeaturePatcher.Normalize(name);
    if (FeaturePatcher.Unsupported.Contains(feature))
    {
        throw new GeneratorException(
            $"{feature} sonradan değiştirilemez: kimlik tablolarının anahtar tipini (mevcut veri ve tüm ilişkiler) değiştirir. " +
            "Yeni bir çözüm oluşturup (canfxgen new) kodu taşımak daha güvenli.");
    }

    var warnings = new List<string>();
    Dictionary<string, string> options = FeaturePatcher.ReadOptions(layout, warnings);
    if (FeaturePatcher.IsEnabled(options, feature) == enable)
        throw new GeneratorException($"{feature} zaten {(enable ? "açık" : "kapalı")}.");
    // Yalnızca gerçekten değişen seçenekler.
    IReadOnlyDictionary<string, string> changes = FeaturePatcher.OptionChanges(feature, enable)
        .Where(c => options.GetValueOrDefault(c.Key) != c.Value)
        .ToDictionary(c => c.Key, c => c.Value, StringComparer.Ordinal);

    string temp = Path.Combine(Path.GetTempPath(), "canfxgen-" + Guid.NewGuid().ToString("N")[..8]);
    try
    {
        // Şablon iki kez üretilir: projenin seçenekleriyle (taban) ve özellik değiştirilmiş haliyle (hedef); fark uygulanır.
        string baseDirectory = Path.Combine(temp, "base");
        string targetDirectory = Path.Combine(temp, "target");
        if (!a.Json)
            Console.WriteLine(Dim("Şablon karşılaştırma için üretiliyor ..."));
        RunTemplate(layout.RootNamespace, baseDirectory, options);
        var target = new Dictionary<string, string>(options, StringComparer.Ordinal);
        foreach ((string key, string value) in changes)
            target[key] = value;
        RunTemplate(layout.RootNamespace, targetDirectory, target);

        // Veriyle ilgili sonuçlar önizlemede de görünür (uygulamadan önce bilinsin).
        if (FeaturePatcher.DataWarning(feature, enable) is { } dataWarning)
            warnings.Add(dataWarning);

        GenerationPlan plan = FeaturePatcher.Plan(layout, baseDirectory, targetDirectory, feature, enable, warnings, changes);
        string title = $"{feature} {(enable ? "eklendi" : "çıkarıldı")}";
        if (a.Flag("preview") || a.Flag("dry-run"))
            return PrintPreview(a, layout, plan, title, warnings);

        IReadOnlyList<ChangeResult> results = plan.Apply();
        warnings.Add("Derle ve dene: dotnet build. Yeni ayarlar appsettings.json'da; Development'ta servis gerekiyorsa docker'dan kendiliğinden başlatılır.");
        if (FeaturePatcher.ChangesSchemaFor(feature, changes))
            warnings.Add($"{feature} tablo {(enable ? "ekler" : "kaldırır")}: migration kullanıyorsan yeni bir migration ekle " +
                $"(canfxgen migration add {(enable ? "Add" : "Remove")}{feature}; Rider: CanFx → Migrations). Database:StartupMode = Recreate ise açılışta kendiliğinden.");
        return Report(a, layout, results, title, warnings, new { Feature = feature, Enable = enable });
    }
    finally
    {
        if (Directory.Exists(temp))
            Directory.Delete(temp, recursive: true);
    }
}

static void RunTemplate(string name, string output, IReadOnlyDictionary<string, string> options)
{
    var arguments = new List<string> { "new", "canfx-monolith", "-n", name, "-o", output };
    arguments.AddRange(FeaturePatcher.TemplateArguments(options));
    var info = new ProcessStartInfo("dotnet", arguments) { UseShellExecute = false, RedirectStandardOutput = true, RedirectStandardError = true };
    using Process process = Process.Start(info) ?? throw new GeneratorException("dotnet çalıştırılamadı.");
    string stdout = process.StandardOutput.ReadToEnd();
    string stderr = process.StandardError.ReadToEnd();
    process.WaitForExit();
    if (process.ExitCode != 0)
    {
        throw new GeneratorException(
            "Şablon üretilemedi (karşılaştırma için gerekli). Şablon kurulu mu: dotnet new install CanFx.Templates\n" + (stderr + stdout).Trim());
    }
}

// ================================================================ rate-limit

int RateLimit(Arguments a)
{
    if (!a.Json)
        Banner();
    SolutionLayout layout = Layout(a);
    string policy = a.Positional(1) ?? Text($"Hız sınırı {G("politikası")} (ör. reports; hazır: auth, sensitive)");
    string target = a.Positional(2) ?? Text($"Hangi {G("uç")}: istek (CreateReportCommand), Controller.Action ya da controller/özellik");

    int permit = a.Option("permit") is { } p ? int.TryParse(p, out int value) ? value : throw new GeneratorException($"--permit sayı olmalı: {p}") : 60;
    var options = new RateLimitOptions
    {
        Remove = a.Flag("remove"),
        PermitLimit = permit,
        Window = a.Option("window") ?? "00:01:00",
        PartitionBy = a.Option("partition-by") ?? "UserOrIp",
    };

    var warnings = new List<string>();
    GenerationPlan plan = RateLimitBinder.Plan(layout, policy, target, options, warnings);
    string title = options.Remove ? $"{target}: hız sınırı kaldırıldı" : $"{target}: '{policy}' hız sınırı";
    if (a.Flag("preview") || a.Flag("dry-run"))
        return PrintPreview(a, layout, plan, title, warnings);

    return Report(a, layout, plan.Apply(), title, warnings, new { Policy = policy, Target = target, options.Remove });
}

int PrintPreview(Arguments a, SolutionLayout layout, GenerationPlan plan, string title, IReadOnlyList<string> warnings)
{
    List<FilePreview> previews = plan.Preview().Where(p => p.Kind is ChangeKind.Created or ChangeKind.Overwritten or ChangeKind.Updated or ChangeKind.Deleted or ChangeKind.Failed).ToList();
    if (a.Json)
    {
        Console.WriteLine(JsonSerializer.Serialize(new
        {
            ok = previews.All(p => p.Kind != ChangeKind.Failed),
            solution = layout.Root,
            preview = true,
            warnings,
            changes = previews.Select(p => new { p.Path, p.Kind, Diff = Diff.Unified(p.Before, p.After) }),
        }, json));
        return 0;
    }

    Console.WriteLine($"{title} {Dim("(önizleme: hiçbir dosya değiştirilmedi)")}");
    foreach (FilePreview preview in previews)
    {
        Console.WriteLine();
        Console.WriteLine($"{preview.Kind switch { ChangeKind.Created => "🆕", ChangeKind.Deleted => "🗑 ", ChangeKind.Failed => "❌", _ => "🔼" }} {B(Path.GetRelativePath(layout.Root, preview.Path))}");
        foreach (string line in Diff.Unified(preview.Before, preview.After).Split('\n', StringSplitOptions.RemoveEmptyEntries))
            Console.WriteLine(line.StartsWith('+') ? G(line) : line.StartsWith('-') ? R(line) : Dim(line));
    }

    if (previews.Count == 0)
        Console.WriteLine(Dim("Değişiklik yok (zaten istenen durumda)."));
    foreach (string warning in warnings)
        Console.WriteLine($"⚠️  {warning}");
    Console.WriteLine(Dim("\nUygulamak için aynı komutu --preview olmadan çalıştır."));
    return 0;
}

int Request(Arguments a, bool isCommand)
{
    Banner();
    SolutionLayout layout = Layout(a);
    string kind = isCommand ? "komut" : "sorgu";

    string name = a.Positional(2) ?? Text($"Yeni {G(kind)} adı");
    if (string.IsNullOrWhiteSpace(name))
        throw new GeneratorException($"{kind} adı gerekli: canfxgen generate {(isCommand ? "command SyncUser Users" : "query GetUserByEmail Users")}");

    string feature = a.Positional(3) ?? Select($"{Names.Pascal(kind)} hangi {G("özellikte")}?", FeatureGenerator.ListFeatures(layout));

    (bool caching, bool logging, bool transaction, bool secured, _) = Mechanisms(a, includeTransaction: isCommand, includeDynamic: false);
    var options = new RequestOptions
    {
        Caching = caching,
        Logging = logging,
        Transaction = transaction,
        Secured = secured,
        EndpointMethod = a.Option("endpoint-method"),
    };

    GenerationPlan plan = isCommand
        ? FeatureGenerator.PlanCommand(layout, feature, name, options)
        : FeatureGenerator.PlanQuery(layout, feature, name, options);
    IReadOnlyList<ChangeResult> results = plan.Apply();
    return Report(a, layout, results, $"{feature}: {Names.Pascal(name)} ({kind})", [], new { Feature = feature, Name = name });
}

// ================================================================ listeler

int Entities(Arguments a)
{
    SolutionLayout layout = Layout(a);
    IReadOnlyList<(string Name, string FilePath)> entities = EntityReader.List(layout);
    if (a.Json)
    {
        Console.WriteLine(JsonSerializer.Serialize(new { ok = true, solution = layout.Root, entities = entities.Select(e => new { e.Name, e.FilePath }) }, json));
        return 0;
    }

    foreach ((string name, string path) in entities)
        Console.WriteLine($"{name,-30} {Dim(Path.GetRelativePath(layout.Root, path))}");
    return 0;
}

int Features(Arguments a)
{
    SolutionLayout layout = Layout(a);
    IReadOnlyList<string> features = FeatureGenerator.ListFeatures(layout);
    if (a.Json)
    {
        Console.WriteLine(JsonSerializer.Serialize(new { ok = true, solution = layout.Root, features }, json));
        return 0;
    }

    foreach (string feature in features)
        Console.WriteLine(feature);
    return 0;
}

// ================================================================ yardımcılar

SolutionLayout Layout(Arguments a, string? hint = null)
{
    SolutionLayout layout = SolutionLayout.Find(hint ?? Directory.GetCurrentDirectory());
    if (Interactive && !a.Json)
        Console.WriteLine($"Seçili {G("çözüm")}: {B(Path.GetFileName(layout.Root))}.");
    return layout;
}

(SolutionLayout Layout, EntityModel Entity) SelectEntity(Arguments a, int index)
{
    string? target = a.Positional(index);
    SolutionLayout layout = Layout(a, target is not null && target.EndsWith(".cs", StringComparison.OrdinalIgnoreCase) ? target : null);
    if (target is null)
    {
        IReadOnlyList<(string Name, string FilePath)> entities = EntityReader.List(layout).Where(e => e.Name != "AppUser").ToList();
        if (entities.Count == 0)
            throw new GeneratorException($"Domain'de entity yok ({layout.Domain}). Entity'yi Entities klasörüne yazıp tekrar dene.");
        target = Select($"Hangi {G("entity")}?", entities.Select(e => e.Name).ToList());
    }

    return (layout, EntityReader.Read(layout, target));
}

/// <summary>
/// Mekanizmalar: bayrak verilmişse (-c -l -t -s -d) yalnızca onlar; verilmemişse etkileşimli seçim (hepsi işaretli),
/// etkileşimsiz çalışmada hepsi açık.
/// </summary>
(bool Caching, bool Logging, bool Transaction, bool Secured, bool Dynamic) Mechanisms(Arguments a, bool includeTransaction, bool includeDynamic)
{
    string[] flags = ["caching", "logging", "transaction", "secured", "dynamic-query", "no-mechanisms"];
    if (flags.Any(a.Flag))
        return (a.Flag("caching"), a.Flag("logging"), a.Flag("transaction"), a.Flag("secured"), a.Flag("dynamic-query"));

    if (!Interactive)
        return (true, true, true, true, true);

    var options = new List<(string, bool)> { ("Caching", true), ("Logging", true) };
    if (includeTransaction)
        options.Add(("Transaction", true));
    options.Add(("Secured Operation", true));
    if (includeDynamic)
        options.Add(("Dynamic Query", true));

    IReadOnlyList<string> chosen = MultiSelect($"Hangi {G("mekanizmalar")} kullanılsın?", options);
    return (chosen.Contains("Caching"), chosen.Contains("Logging"), chosen.Contains("Transaction"), chosen.Contains("Secured Operation"), chosen.Contains("Dynamic Query"));
}

int Report(Arguments a, SolutionLayout layout, IReadOnlyList<ChangeResult> results, string title, IReadOnlyList<string> warnings, object details)
{
    bool failed = results.Any(r => r.Kind == ChangeKind.Failed);
    if (a.Json)
    {
        Console.WriteLine(JsonSerializer.Serialize(new { ok = !failed, solution = layout.Root, entity = details, warnings, changes = results }, json));
        return failed ? 1 : 0;
    }

    Console.WriteLine(title);

    void Section(string header, Func<ChangeResult, bool> filter, string mark)
    {
        List<ChangeResult> items = results.Where(filter).ToList();
        if (items.Count == 0)
            return;
        Console.WriteLine($"{mark} {G(header)}");
        foreach (ChangeResult item in items)
            Console.WriteLine($"   {B(Path.GetRelativePath(layout.Root, item.Path))}{(item.Note is null ? string.Empty : Dim($"  ({item.Note})"))}");
    }

    Section("Üretilen dosyalar:", r => r.Kind is ChangeKind.Created or ChangeKind.Overwritten, "🆕");
    Section("Güncellenen dosyalar:", r => r.Kind == ChangeKind.Updated, "🔼");
    Section("Atlanan dosyalar (zaten var, değiştirilmedi):", r => r.Kind == ChangeKind.Skipped, "⏭ ");
    Section("Silinen dosyalar:", r => r.Kind == ChangeKind.Deleted, "🗑 ");
    Section("Başarısız:", r => r.Kind == ChangeKind.Failed, "❌");

    foreach (string warning in warnings)
        Console.WriteLine(Warn("⚠ " + warning));

    Console.WriteLine(Dim("Tamamlanacak yerler 'TODO(canfxgen)' ile işaretli (Rider: View → Tool Windows → TODO)."));
    return failed ? 1 : 0;
}

int Fail(string message, bool asJson)
{
    if (asJson)
        Console.WriteLine(JsonSerializer.Serialize(new { ok = false, error = message }, json));
    else
        Console.Error.WriteLine("Hata: " + message);
    return 2;
}

static IReadOnlyList<string> NameList(string? text) =>
    text is null ? [] : text.Split(',', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries);

static int Print(string text)
{
    Console.WriteLine(text);
    return 0;
}

static string Version() =>
    typeof(CrudGenerator).Assembly.GetCustomAttribute<AssemblyInformationalVersionAttribute>()?.InformationalVersion.Split('+')[0] ?? "?";

static string Help() => """
    canfxgen — CanFx kod üretici (nArchitecture düzeni)

    ÖRNEKLER:
        canfxgen new MyShop
        canfxgen generate crud Brand
        canfxgen generate command SyncBrand Brands
        canfxgen generate query GetBrandByName Brands
        canfxgen generate dynamic-query Brand
        canfxgen add feature redis --preview
        canfxgen remove feature search
        canfxgen rate-limit reports GetBrandReportQuery --permit 20 --partition-by Tenant
        canfxgen enable caching Brand --preview
        canfxgen disable secured logging CreateBrandCommand

    KOMUTLAR:
        new [Ad]                  CanFx şablonuyla yeni çözüm (veritabanı ve özellikler sorulur)
        generate (g)              Kod üret: crud, command, query, dynamic-query (canfxgen generate --help)
        report                    Rapor tasarımcısı (Rider eklentisi de bunu kullanır; canfxgen report --help)
        add / remove feature <Ad> Şablon özelliğini sonradan ekler / çıkarır: redis, search, event-bus, hangfire,
                                  file-storage, realtime, sms, open-telemetry, postman, audit-trail, settings,
                                  reporting, otp, email-two-factor, passkey, external-login, captcha, multi-tenancy, resilience, kvkk
                                  (paket, kayıt, appsettings, docker-compose birlikte). Event bus broker'sız kurulur:
                                  Kafka / RabbitMQ / Azure Service Bus'ı elle eklersin (EventBusServiceRegistration.cs TODO).
                                  --preview: değişiklikleri göster, yazma
        rate-limit <Politika> <Uç> Uca hız sınırı bağlar ([EnableRateLimiting]); politika appsettings'te yoksa eklenir.
                                  Uç: istek (CreateReportCommand), Controller.Action, controller ya da özellik.
                                  --permit 60 --window 00:01:00 --partition-by UserOrIp|Ip|Tenant, --remove, --preview
                                  Hazır politikalar: auth (giriş/kayıt), sensitive (kod gönderme, şifre)
        enable / disable          Mekanizmayı sonradan aç / kapat: caching, logging, transaction, secured, dynamic-query
                                  Hedef: istek (CreateBrandCommand), özellik (Brands), entity (Brand) ya da dosya yolu.
                                  --preview: değişiklikleri göster, dosyalara yazma
        mechanisms <Hedef>        Hedefteki mekanizmaların durumu (açık / kapalı / karışık; --json)
        database [postgres|sqlserver]  Veritabanını seçer: sağlayıcı satırı, docker-compose servisi, bağlantı dizesi ve
                                  DevServices yorumdan açılır (diğeri kapanır). Paketi sen eklersin (dotnet add
                                  package; eksikse komut yazılır). Argümansız: mevcut seçim.
                                  Başka bir veritabanı elle ayarlanabilir; canfxgen ona dokunmaz. --preview
        migration <İşlem>         EF Core migration (Persistence + WebAPI kendiliğinden): add <Ad> [--startup-mode
                                  Migrate], remove [--force], list, update [<Migration>]
        entities                  Domain'deki entity'leri listeler
        features                  Application/Features altındaki özellikleri listeler
        version                   Sürümü yazar

    SEÇENEKLER:
            --json                Makine okunur çıktı, soru sorulmaz (IDE eklentileri için)
        -h, --help                Yardım
        -v, --version             Sürüm
    """;

static string ReportHelp() => """
    canfxgen report — belge raporları (.cfxreport) için tasarım komutları

    ÖRNEKLER:
        canfxgen report schema
        canfxgen report new Satislar --source sales
        canfxgen report validate src/Shop.Persistence/Reports/Satislar.cfxreport
        canfxgen report preview src/Shop.Persistence/Reports/Satislar.cfxreport --count 100 --format pdf --culture en-US

    KOMUTLAR:
        schema                    [ReportSource("ad")] ile işaretli satır tipleri ve alanları (kod derlenmeden okunur)
        list                      Çözümdeki .cfxreport dosyaları
        functions                 İfade fonksiyonları (ifade editörünün otomatik tamamlaması)
        auto [Ad] --source <kaynak> Şemadan otomatik rapor: alanları seçer ve sıralar, sütun genişliklerini ve sayfa yönünü
                                  ayarlar, sayısal alanların toplamını yazar. --fields a,b (sütunlar, sırayla), --groups a,b
                                  (dıştan içe), --no-totals, --orientation portrait|landscape|auto, --title <başlık>,
                                  --print (dosya yazmadan raporu ve kararı döndürür), --folder, --preview, --force
        new <Ad> --source <kaynak>  Yeni rapor iskeleti (başlık, sütunlar, Sayfa X / Y). Klasör: --folder (varsayılan
                                  Persistence/Reports); projeye EmbeddedResource satırı eklenir. --preview, --force
        validate <dosya>          Bütün hatalar (çalışma zamanıyla aynı denetim; alt raporlar dahil)
        preview <dosya>           Sahte veriyle önizleme (alan adından tür tahmini, CanFx.FakeData): --count <N> (50),
                                  --seed <N>, --format html|pdf|xlsx|xls|csv|docx|rtf|mht|txt, --culture <kültür>, --output <dosya>,
                                  --params "baslangic=2025-01-01; ulke=TR", --fonts <klasör> (varsayılan: ilk
                                  Fonts klasörü; .ttf dosyaları PDF'e gömülür), --download-fonts (eksik aileler
                                  Google Fonts'tan), --font-cache <klasör>
        fonts                     Google Fonts kataloğu: --search <ad>; --install <aile> indirir (önbellek:
                                  --font-cache <klasör>, varsayılan uygulamanınkiyle aynı)

    ORTAK:
        --project <klasör>        Çözüm (varsayılan: dosyanın ya da çalışılan klasörün çözümü)
        --lang <dil>              Mesajların dili (tr, en); Rider eklentisi IDE'nin dilini verir
        --json                    Makine okunur çıktı
    """;

static string GenerateHelp() => """
    canfxgen generate — kod üret

    ÖRNEKLER:
        canfxgen generate entity Brand                 (Domain/Entities/Brand.cs; taban sınıf seçenekleri dosyada)
        canfxgen generate entity Product --folder src/Shop.Domain/Catalog --id int
        canfxgen generate crud                         (entity ve mekanizmalar sorulur)
        canfxgen generate crud Brand -c -l -t -s -d
        canfxgen generate crud src/Shop.Domain/Entities/Brand.cs --plural Brands
        canfxgen generate fake-data Category --count 10
        canfxgen generate fake-data Product --count 50 --kinds "Name=ProductName; Price=Price(50, 5000)"
        canfxgen generate report-source Sale --report Satislar
        canfxgen generate report-source Product --relations auto          (CategoryId → CategoryName; EF Core modelinden)
        canfxgen generate report-source OrderLine --master Order --report Siparisler   (ana-detay: siparişe göre gruplu)
        canfxgen generate command SyncBrand Brands -e Put
        canfxgen generate query GetBrandByName Brands -c -s
        canfxgen generate dynamic-query Brand

    ÜRETİMLER:
        entity [Ad]                       Domain'de yeni entity; taban sınıf seçenekleri ve ekledikleri alanlar yorumda
                                          (--folder <klasör>: Domain içinde başka klasör, --id Guid|int|long)
        crud [Entity]                     Create/Update/Delete komutları, GetById/GetList(+ByDynamic) sorguları, yanıtlar,
                                          Messages/OperationClaims, MappingProfiles, BusinessRules, repository, servis
                                          (IXService/XManager), EF yapılandırması, controller; DbSet, kayıtlar, yetkiler, çeviri
        fake-data [Entity]                Sahte veri (CanFx.FakeData): Persistence/EntityConfigurations/FakeData/{Entity}FakeData.cs,
                                          {Entity}Configuration'a builder.HasData(...) (migration'a yazılır, her ortama gider).
                                          Aynı ayarlar → aynı veri. Tür alan adından tahmin edilir; ilişkiler ({X}Id)
                                          X'in sahte kayıtlarından seçilir (önce X'i üret).
                                          --count <N> (20), --seed <N>, --start-id <N> (int/long anahtar, 1000001),
                                          --kinds "Name=ProductName; Price=Price(50, 5000); Status=Pick(Draft, Active)",
                                          --kinds-list (türler), --describe (alanlar + örnek kayıtlar, JSON),
                                          --remove (dosyayı ve HasData satırını siler), --preview
        report-source [Entity]            Rapor veri kaynağı (raporlama açıksa): Persistence/Reports/{Entity}ReportRow.cs
                                          ([ReportSource], alanların başlık / biçim / gizliliği) ve
                                          PersistenceServiceRegistration'a reporting.AddSource(...).
                                          --name <kaynak> (çoğulun camelCase'i), --caption <görünen ad>,
                                          --fields "OrderNo,OrderDate,Quantity" (varsayılan: hepsi),
                                          --captions "OrderNo=Sipariş no; Quantity=Adet",
                                          --report <Ad> (bu kaynaktan Reports/<Ad>.cfxreport da),
                                          --report-file <json> (raporun içeriği: Rider Report Wizard'ın çıktısı; yoksa iskelet),
                                          --describe (JSON), --preview
        command [Ad] [Özellik]            Özelliğe komut (+ yanıt, validator, yetki, controller ucu)
        query [Ad] [Özellik]              Özelliğe sorgu (+ yanıt, validator, yetki, controller ucu)
        dynamic-query [Entity]            CRUD'a sonradan dinamik filtre/sıralama sorgusu

    MEKANİZMALAR (hiçbiri verilmezse sorulur; etkileşimsizde hepsi açık):
        -c, --caching                     Sorgular önbelleğe alınır (kayıt değişince kendiliğinden silinir)
        -l, --logging                     Komutlar loglanır
        -t, --transaction                 Komutlar transaction içinde (kapalıysa handler kendisi kaydeder)
        -s, --secured                     Yetki kontrolü (OperationClaims)
        -d, --dynamic-query               GetListByDynamic (yalnızca crud)

    DİĞER:
        -e, --endpoint-method <Metot>     Controller ucu: Get, Post, Put, Delete (komut: Post, sorgu: Get)
            --plural <Çoğul>              Çoğul ad (varsayılan: İngilizce kurallar)
            --json                        Makine okunur çıktı (IDE eklentileri için)
    """;
