// ReportModel.kt: Rapor dosyasının ağacı üzerinde tasarımcının işlemleri: bantlar, öğeler, sayfa ölçüleri (mm).
package com.canfx.canfxgen.report

/**
 * Bant: dosyadaki yeri ([slot]: `reportHeader`, `groups[0].header` ...), görünen adı ve ağaçtaki nesnesi.
 * Sayfa başlığı / altlığı her sayfada basılır ([page]).
 */
internal data class BandRef(val slot: String, val label: String, val band: MutableMap<String, Any?>, val page: Boolean)

/**
 * `.cfxreport` dosyasının ağacı (JSON okuyucunun verdiği LinkedHashMap / ArrayList). Tasarımcı yalnızca bu ağacı
 * değiştirir; dosyaya [ReportJson] yazar. Bilinmeyen alanlar olduğu gibi korunur (yeni CanFx sürümlerinin alanları kaybolmaz).
 * Ölçüler milimetre.
 */
internal class ReportModel(val root: MutableMap<String, Any?>) {
    val page: MutableMap<String, Any?>
        get() = root["page"].mutableObj() ?: linkedMapOf<String, Any?>().also { root["page"] = it }

    /** Kağıt (mm): <c>ReportPage.PaperMillimeters</c> ile aynı kural. */
    val paper: Pair<Double, Double>
        get() {
            val (w, h) = when (page.text("size") ?: "A4") {
                "A3" -> 297.0 to 420.0
                "A5" -> 148.0 to 210.0
                "Letter" -> 215.9 to 279.4
                "Legal" -> 215.9 to 355.6
                "Custom" -> page.num("width") to page.num("height")
                else -> 210.0 to 297.0
            }
            val landscape = page.text("orientation") == "Landscape"
            return if (landscape) maxOf(w, h) to minOf(w, h) else minOf(w, h) to maxOf(w, h)
        }

    /** Kenar boşlukları içindeki genişlik (mm). */
    val contentWidth: Double
        get() = maxOf(20.0, paper.first - page.num("marginLeft", 15.0) - page.num("marginRight", 15.0))

    val groups: MutableList<Any?>
        get() = root["groups"].mutableArr() ?: arrayListOf<Any?>().also { root["groups"] = it }

    val dataSource: String? get() = root.text("dataSource")

    /**
     * Bantlar basılış düzeninde: üst kenar boşluğu, rapor başlığı, sayfa başlığı, grup başlıkları, detay (ya da dikey bantlar),
     * grup altlıkları, rapor altlığı, sayfa altlığı, alt kenar boşluğu, veri yok.
     */
    fun bands(): List<BandRef> = buildList {
        fun band(slot: String, label: String, value: Any?, page: Boolean = false) {
            value.mutableObj()?.let { owner ->
                add(BandRef(slot, label, owner, page))
                // Alt bantlar (SubBands): bandın hemen altında.
                owner["subBands"].mutableArr()?.forEachIndexed { i, sub -> band("$slot.subBands[$i]", "$label: Sub-Band ${i + 1}", sub, page) }
            }
        }
        band("topMargin", "Top Margin", root["topMargin"])
        band("reportHeader", "Report Header", root["reportHeader"])
        band("pageHeader", "Page Header", root["pageHeader"], page = true)
        groups.forEachIndexed { i, g -> band("groups[$i].header", "Group Header: ${g.mutableObj()?.text("expression") ?: "?"}", g.mutableObj()?.get("header")) }
        band("detail", "Detail", root["detail"])
        // Dikey bantlar (satırlar sütun): başlık, detay, toplam sütunu.
        root["verticalBands"].mutableObj()?.let { vertical ->
            for ((key, label) in VERTICAL) band("verticalBands.$key", label, vertical[key])
        }
        // Detay raporları (master-detail): ana detayın altında, kendi bantlarıyla.
        existingDetails.forEachIndexed { i, entry ->
            val detail = entry.mutableObj() ?: return@forEachIndexed
            val report = detail["report"].mutableObj() ?: return@forEachIndexed
            val name = detailName(i)
            val prefix = "detailReports[$i]"
            band("$prefix.reportHeader", "$name: Header", report["reportHeader"])
            val childGroups = report["groups"].mutableArr().orEmpty()
            childGroups.forEachIndexed { g, group -> band("$prefix.groups[$g].header", "$name: Group Header: ${group.mutableObj()?.text("expression") ?: "?"}", group.mutableObj()?.get("header")) }
            band("$prefix.detail", "$name: Detail", report["detail"])
            childGroups.indices.reversed().forEach { g -> band("$prefix.groups[$g].footer", "$name: Group Footer: ${childGroups[g].mutableObj()?.text("expression") ?: "?"}", childGroups[g].mutableObj()?.get("footer")) }
            band("$prefix.reportFooter", "$name: Footer", report["reportFooter"])
            band("$prefix.noData", "$name: No Data", report["noData"])
        }
        groups.indices.reversed().forEach { i -> band("groups[$i].footer", "Group Footer: ${groups[i].mutableObj()?.text("expression") ?: "?"}", groups[i].mutableObj()?.get("footer")) }
        band("reportFooter", "Report Footer", root["reportFooter"])
        band("pageFooter", "Page Footer", root["pageFooter"], page = true)
        band("bottomMargin", "Bottom Margin", root["bottomMargin"])
        band("noData", "No Data", root["noData"])
    }

    fun band(slot: String): BandRef? = bands().firstOrNull { it.slot == slot }

    /** Okumak için (dosyaya boş liste yazılmasın). */
    val existingDetails: List<Any?>
        get() = root["detailReports"].mutableArr().orEmpty()

    val detailReports: MutableList<Any?>
        get() = root["detailReports"].mutableArr() ?: arrayListOf<Any?>().also { root["detailReports"] = it }

    /** Detay raporunun görünen adı: adı, yoksa veri kaynağı. */
    fun detailName(index: Int): String {
        val detail = existingDetails.getOrNull(index).mutableObj()
        val label = detail?.text("name")?.takeIf { it.isNotBlank() } ?: detail?.get("report").mutableObj()?.text("dataSource") ?: "${index + 1}"
        return "Detail Report $label"
    }

    /** `detailReports[i]...` yuvasının detay raporu ve kalan yolu (`detail`, `groups[0].header` ...). */
    fun detailOf(slot: String): Triple<Int, MutableMap<String, Any?>, String>? {
        val match = Regex("""detailReports\[(\d+)]\.(.+)""").matchEntire(slot) ?: return null
        val index = match.groupValues[1].toInt()
        val detail = existingDetails.getOrNull(index).mutableObj() ?: return null
        return Triple(index, detail, match.groupValues[2])
    }

    /** Detay raporu ekler: ana satırla ilişki ([parentKey] = [childKey]) ve kaynak; başlıklı bir detay bandıyla. */
    fun addDetailReport(dataSource: String, parentKey: String, childKey: String) {
        detailReports.add(linkedMapOf<String, Any?>(
            "parentKey" to parentKey,
            "childKey" to childKey,
            "report" to linkedMapOf<String, Any?>(
                "dataSource" to dataSource,
                "detail" to linkedMapOf<String, Any?>("height" to 6.0, "items" to arrayListOf<Any?>()),
            ),
        ))
    }

    fun removeDetailReport(index: Int) {
        if (index in detailReports.indices) detailReports.removeAt(index)
        if (detailReports.isEmpty()) root.remove("detailReports")
    }

    /** Bandı ekler (yoksa): yükseklik 10 mm, öğesiz. Grup bantları için [slot] `groups[i].header` / `groups[i].footer`. */
    fun addBand(slot: String) {
        val band = linkedMapOf<String, Any?>("height" to 10.0, "items" to arrayListOf<Any?>())
        detailOf(slot)?.let { (_, detail, rest) ->
            ReportModel(detail["report"].mutableObj() ?: return).addBand(rest)
            return
        }
        val match = Regex("""groups\[(\d+)]\.(header|footer)""").matchEntire(slot)
        if (match != null) {
            groups.getOrNull(match.groupValues[1].toInt()).mutableObj()?.put(match.groupValues[2], band)
            return
        }
        Regex("""verticalBands\.(header|detail|total)""").matchEntire(slot)?.let { vertical ->
            val owner = root["verticalBands"].mutableObj() ?: linkedMapOf<String, Any?>().also { root["verticalBands"] = it }
            if (owner[vertical.groupValues[1]] == null) owner[vertical.groupValues[1]] = band
            return
        }
        if (root[slot] == null) root[slot] = band
    }

    /** Alt bant ekler (DevExpress'teki Insert Sub-Band): 6 mm, öğesiz. */
    fun addSubBand(slot: String) {
        val owner = band(slot)?.band ?: return
        val list = owner["subBands"].mutableArr() ?: arrayListOf<Any?>().also { owner["subBands"] = it }
        list.add(linkedMapOf<String, Any?>("height" to 6.0, "items" to arrayListOf<Any?>()))
    }

    fun removeBand(slot: String) {
        Regex("""(.+)\.subBands\[(\d+)]""").matchEntire(slot)?.let { match ->
            val owner = band(match.groupValues[1])?.band ?: return
            val list = owner["subBands"].mutableArr() ?: return
            val index = match.groupValues[2].toInt()
            if (index in list.indices) list.removeAt(index)
            if (list.isEmpty()) owner.remove("subBands")
            return
        }
        detailOf(slot)?.let { (_, detail, rest) ->
            ReportModel(detail["report"].mutableObj() ?: return).removeBand(rest)
            return
        }
        val match = Regex("""groups\[(\d+)]\.(header|footer)""").matchEntire(slot)
        if (match != null) {
            groups.getOrNull(match.groupValues[1].toInt()).mutableObj()?.put(match.groupValues[2], null)
            return
        }
        Regex("""verticalBands\.(header|detail|total)""").matchEntire(slot)?.let { vertical ->
            val owner = root["verticalBands"].mutableObj() ?: return
            owner.remove(vertical.groupValues[1])
            // Bantsız dikey bant ayarı kalmasın (genişlikler tek başına anlamsız).
            if (VERTICAL.none { owner[it.first] != null }) root.remove("verticalBands")
            return
        }
        root[slot] = null
    }

    /** Grup ekler (en içe): başlık ve altlık bantlarıyla. */
    fun addGroup(expression: String) {
        groups.add(linkedMapOf<String, Any?>(
            "expression" to expression,
            "header" to linkedMapOf<String, Any?>("height" to 8.0, "items" to arrayListOf<Any?>(textItem(0.0, 1.0, 80.0, 6.0, "{$expression}").apply { put("bold", true) })),
            "footer" to linkedMapOf<String, Any?>("height" to 8.0, "items" to arrayListOf<Any?>()),
        ))
    }

    fun removeGroup(index: Int) {
        if (index in groups.indices) groups.removeAt(index)
    }

    companion object {
        /** Sabit bantlar (yuva → görünen ad): bant menüsü, Insert Band ve bantlar diyaloğu. */
        val FIXED_BANDS = listOf(
            "topMargin" to "Top Margin", "reportHeader" to "Report Header", "pageHeader" to "Page Header", "detail" to "Detail",
            "verticalBands.header" to "Vertical Header", "verticalBands.detail" to "Vertical Detail", "verticalBands.total" to "Vertical Total",
            "reportFooter" to "Report Footer", "pageFooter" to "Page Footer", "bottomMargin" to "Bottom Margin", "noData" to "No Data",
        )

        /** Dikey bantlar: anahtar → görünen ad. */
        val VERTICAL = listOf("header" to "Vertical Header", "detail" to "Vertical Detail", "total" to "Vertical Total")

        fun items(band: MutableMap<String, Any?>): MutableList<Any?> =
            band["items"].mutableArr() ?: arrayListOf<Any?>().also { band["items"] = it }

        fun textItem(x: Double, y: Double, width: Double, height: Double, text: String) =
            linkedMapOf<String, Any?>("type" to "text", "x" to x, "y" to y, "width" to width, "height" to height, "text" to text)

        /** Araç kutusundan yeni öğe (mm). */
        fun newItem(type: String, x: Double, y: Double, width: Double): MutableMap<String, Any?> = when (type) {
            "line" -> linkedMapOf("type" to "line", "x" to x, "y" to y, "width" to minOf(60.0, width), "height" to 0.0)
            "rectangle" -> linkedMapOf("type" to "rectangle", "x" to x, "y" to y, "width" to 40.0, "height" to 15.0)
            "table" -> linkedMapOf(
                "type" to "table", "x" to x, "y" to y, "width" to minOf(120.0, width), "height" to 12.0,
                "columns" to arrayListOf<Any?>(60.0, 60.0),
                "rows" to arrayListOf<Any?>(
                    linkedMapOf("header" to true, "cells" to arrayListOf<Any?>(linkedMapOf<String, Any?>("text" to "Column 1"), linkedMapOf<String, Any?>("text" to "Column 2"))),
                    linkedMapOf("repeat" to true, "cells" to arrayListOf<Any?>(linkedMapOf<String, Any?>("text" to ""), linkedMapOf<String, Any?>("text" to ""))),
                ),
            )
            "matrix" -> linkedMapOf(
                "type" to "matrix", "x" to x, "y" to y, "width" to minOf(150.0, width), "height" to 12.0,
                "rows" to arrayListOf<Any?>(), "columns" to arrayListOf<Any?>(), "measures" to arrayListOf<Any?>(),
            )
            "chart" -> linkedMapOf(
                "type" to "chart", "x" to x, "y" to y, "width" to minOf(120.0, width), "height" to 60.0, "kind" to "Column",
                "category" to "", "series" to arrayListOf<Any?>(linkedMapOf<String, Any?>("value" to "Count()")),
            )
            "image" -> linkedMapOf("type" to "image", "x" to x, "y" to y, "width" to 30.0, "height" to 20.0, "sizing" to "Zoom")
            "checkbox" -> linkedMapOf("type" to "checkbox", "x" to x, "y" to y, "width" to 35.0, "height" to 5.0, "checked" to "false", "text" to "Check box")
            "pageinfo" -> linkedMapOf("type" to "pageinfo", "x" to x, "y" to y, "width" to 40.0, "height" to 6.0, "kind" to "NumberOfTotal")
            "pagebreak" -> linkedMapOf("type" to "pagebreak", "x" to 0.0, "y" to y, "width" to width, "height" to 0.0)
            "barcode" -> linkedMapOf("type" to "barcode", "x" to x, "y" to y, "width" to 45.0, "height" to 15.0, "symbology" to "Code128", "text" to "123456")
            "panel" -> linkedMapOf("type" to "panel", "x" to x, "y" to y, "width" to minOf(80.0, width), "height" to 20.0, "borderWidth" to 0.5, "items" to arrayListOf<Any?>())
            "sparkline" -> linkedMapOf("type" to "sparkline", "x" to x, "y" to y, "width" to 30.0, "height" to 8.0, "value" to "", "view" to "Line")
            "gauge" -> linkedMapOf("type" to "gauge", "x" to x, "y" to y, "width" to 35.0, "height" to 22.0, "value" to "0", "kind" to "Circular", "maximum" to 100.0)
            "shape" -> linkedMapOf("type" to "shape", "x" to x, "y" to y, "width" to 20.0, "height" to 20.0, "kind" to "Ellipse")
            "richtext" -> linkedMapOf("type" to "richtext", "x" to x, "y" to y, "width" to minOf(80.0, width), "height" to 12.0, "text" to "<b>Rich</b> text")
            "comb" -> linkedMapOf("type" to "comb", "x" to x, "y" to y, "width" to 50.0, "height" to 6.0, "text" to "")
            "toc" -> linkedMapOf("type" to "toc", "x" to 0.0, "y" to y, "width" to width, "height" to 30.0, "title" to "Contents")
            "pdf" -> linkedMapOf("type" to "pdf", "x" to 0.0, "y" to y, "width" to width, "height" to 60.0, "generateOwnPages" to true)
            "subreport" -> linkedMapOf("type" to "subreport", "x" to x, "y" to y, "width" to minOf(150.0, width), "height" to 10.0, "reportName" to "", "parameters" to linkedMapOf<String, Any?>())
            else -> textItem(x, y, 40.0, 6.0, "Text")
        }

        /** Kopya (Duplicate): iç içe nesneler de kopyalanır. */
        @Suppress("UNCHECKED_CAST")
        fun deepCopy(value: Any?): Any? = when (value) {
            is Map<*, *> -> LinkedHashMap<String, Any?>().also { copy -> value.forEach { (k, v) -> copy[k.toString()] = deepCopy(v) } }
            is List<*> -> ArrayList<Any?>().also { copy -> value.forEach { copy.add(deepCopy(it)) } }
            else -> value
        }
    }
}
