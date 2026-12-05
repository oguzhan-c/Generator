# Belge raporları

Bu klasördeki `.cfxreport` dosyaları derlemeye gömülür ve uygulama açılırken yüklenir
(`AddDocuments`, `PersistenceServiceRegistration`).

- Önce veri kaynağı: Rider'da entity'ye sağ tık → **CanFx → Report...** ya da
  `canfxgen generate report-source Order --report Siparisler`. Bu klasöre `OrderReportRow.cs` (`[ReportSource("orders")]`
  satır tipi) yazılır, `PersistenceServiceRegistration`'a `reporting.AddSource(...)` eklenir; `--report` ile rapor dosyası da.
- Var olan kaynaktan yeni rapor: `canfxgen report new Satislar --source orders`. Rapor Rider'da **Designer** sekmesinde
  açılır (araç çubuğunda **Report Wizard...**).
- Denetim: `canfxgen report validate Reports/Satislar.cfxreport`
- Sahte veriyle önizleme: `canfxgen report preview Reports/Satislar.cfxreport --format pdf`
- Uçlar: `GET /api/reporting/documents`, `POST /api/reporting/documents/{ad}/pages` (görüntüleyici),
  `POST /api/reporting/documents/{ad}/export` (`Pdf`, `Html`, `Xlsx`, `Csv`).
