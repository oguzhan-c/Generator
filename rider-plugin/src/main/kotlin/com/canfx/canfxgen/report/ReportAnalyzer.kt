// ReportAnalyzer.kt: tasarım denetimi (DevExpress'teki Report Design Analyzer): çalıştırmadan görülebilen yerleşim sorunları.
package com.canfx.canfxgen.report

/**
 * Yerleşim uyarıları: çakışan öğeler, sayfanın (çok sütunluda sütunun) ya da bandın dışına taşan öğeler, boş metin,
 * kaynaksız görüntü, kategorisiz grafik, başlık ve altlığı olmayan grup. İfade ve şema hataları
 * `canfxgen report validate`'ten gelir; bunlar uyarıdır, rapor yine çalışır.
 * Mesajlar öğeyi `Detail.Items[2]` gibi adlandırır (çift tıklayınca yüzeyde seçilir).
 */
internal object ReportAnalyzer {
    private const val TOLERANCE = 0.1 // mm

    fun analyze(model: ReportModel): List<String> = buildList {
        val content = model.contentWidth
        for (ref in model.bands()) {
            val band = ref.band
            val owner = owner(ref.slot)
            val height = band.num("height", 10.0)
            val columns = (band["columnCount"] as? Number)?.toInt() ?: 1
            val width = if (ref.slot.substringAfterLast("].", ref.slot) == "detail" && columns > 1) {
                (band["columnWidth"] as? Number)?.toDouble()?.takeIf { it > 0 } ?: ((content - band.num("columnSpacing") * (columns - 1)) / columns)
            } else {
                content
            }
            val items = ReportModel.items(band).mapNotNull { it.mutableObj() }
            items.forEachIndexed { i, item ->
                val name = "$owner.Items[$i]" + (item.text("name")?.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: "")
                val x = item.num("x")
                val y = item.num("y")
                val w = item.num("width", 30.0)
                val h = item.num("height", 6.0)
                if (x + w > width + TOLERANCE)
                    add("⚠ $name: extends beyond the ${if (width < content) "column" else "page"} width (${fmt(x + w)} > ${fmt(width)} mm).")
                if (y + h > height + TOLERANCE)
                    add("⚠ $name: extends below the band (${fmt(y + h)} > ${fmt(height)} mm)${if (band.flag("canGrow", true)) "; the band grows to fit" else " and is cut off"}.")
                when (item.text("type")) {
                    "text", null -> if (item.text("text").isNullOrBlank()) add("⚠ $name: the label has no text.")
                    "image" -> if (item.text("source").isNullOrBlank() && item.text("data").isNullOrBlank()) add("⚠ $name: the picture has no image or source.")
                    "chart" -> if (item.text("category").isNullOrBlank()) add("⚠ $name: the chart has no category; all rows are one bar.")
                    "subreport" -> if (item.text("reportName").isNullOrBlank() && item["report"] == null) add("⚠ $name: no report is chosen.")
                }
            }

            // Çakışma: metin, tablo, grafik, görüntü ... (çizgi ve dikdörtgen çerçeve olarak üst üste konabilir).
            val solid = items.withIndex().filter { (_, item) -> item.text("type") !in setOf("line", "rectangle") }
            for (a in solid.indices) {
                for (b in a + 1 until solid.size) {
                    val first = solid[a].value
                    val second = solid[b].value
                    if (overlaps(first, second))
                        add("⚠ $owner.Items[${solid[b].index}]: overlaps $owner.Items[${solid[a].index}] (exports to Excel / CSV may merge or shift cells).")
                }
            }
        }

        model.groups.mapNotNull { it.mutableObj() }.forEachIndexed { i, group ->
            if (group["header"] == null && group["footer"] == null)
                add("⚠ Groups[$i]: the group '${group.text("expression") ?: ""}' has neither a header nor a footer; only the sort order changes.")
        }
    }

    private fun overlaps(a: Map<String, Any?>, b: Map<String, Any?>): Boolean {
        val ax = a.num("x"); val ay = a.num("y"); val aw = a.num("width", 30.0); val ah = a.num("height", 6.0)
        val bx = b.num("x"); val by = b.num("y"); val bw = b.num("width", 30.0); val bh = b.num("height", 6.0)
        return ax + TOLERANCE < bx + bw && bx + TOLERANCE < ax + aw && ay + TOLERANCE < by + bh && by + TOLERANCE < ay + ah
    }

    /** `groups[0].header` → `Groups[0].Header` (motorun ve validate'in adları). */
    private fun owner(slot: String): String {
        Regex("""detailReports\[(\d+)]\.(.+)""").matchEntire(slot)?.let { return "DetailReports[${it.groupValues[1]}] → ${owner(it.groupValues[2])}" }
        return slot.replaceFirstChar { it.uppercase() }.replace(".header", ".Header").replace(".footer", ".Footer")
    }

    private fun fmt(value: Double) = ReportJson.number(mm(value))
}
