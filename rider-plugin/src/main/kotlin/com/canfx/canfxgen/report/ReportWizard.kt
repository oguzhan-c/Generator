// ReportWizard.kt: rapor sihirbazı (DevExpress'teki Report Wizard): kaynak, alanlar, gruplar, özetler ve sayfa ayarlarından hazır rapor.
package com.canfx.canfxgen.report

import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.ui.CheckBoxList
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.GridLayout
import javax.swing.BoxLayout
import javax.swing.JComponent
import javax.swing.JPanel

/** Sihirbazın seçimleri. */
internal data class WizardChoices(
    val source: String,
    val title: String,
    val fields: List<FieldInfo>,
    val groups: List<FieldInfo>,
    /** Özetler: alan → fonksiyonlar (Sum, Avg, Min, Max, Count). */
    val summaries: Map<String, List<String>>,
    val landscape: Boolean,
    val pageNumbers: Boolean,
    val zebra: Boolean,
)

/**
 * Report Wizard: tek sayfada adımlar (1 kaynak, 2 alanlar, 3 gruplar, 4 özetler, 5 sayfa). OK ile [choices] dolar; rapor
 * [ReportWizardBuilder] ile kurulur.
 */
internal class ReportWizardDialog(project: Project, private val sources: List<SourceInfo>, current: String?) : DialogWrapper(project) {
    private val source = ComboBox(sources.map { it.name }.toTypedArray()).apply { current?.let { selectedItem = sources.firstOrNull { s -> s.name.equals(it, ignoreCase = true) }?.name ?: selectedItem } }
    private val titleField = JBTextField()
    private val fields = CheckBoxList<FieldInfo>()
    private val groups = CheckBoxList<FieldInfo>()
    private val summaries = CheckBoxList<Pair<String, String>>()
    private val landscape = JBCheckBox("Landscape")
    private val pageNumbers = JBCheckBox("Page numbers in the page footer", true)
    private val zebra = JBCheckBox("Shade every other row", true)

    var choices: WizardChoices? = null
        private set

    init {
        title = "Report Wizard"
        source.addActionListener { fill() }
        fill()
        init()
    }

    private fun selected(): SourceInfo? = sources.firstOrNull { it.name == source.selectedItem }

    private fun fill() {
        val info = selected()
        fields.clear()
        groups.clear()
        summaries.clear()
        titleField.text = info?.caption ?: info?.name ?: ""
        info?.fields.orEmpty().forEach { field ->
            fields.addItem(field, label(field), true)
            groups.addItem(field, label(field), false)
            if (field.type == "Number") for (kind in listOf("Sum", "Avg", "Min", "Max"))
                summaries.addItem(field.name to kind, "$kind of ${label(field)}", kind == "Sum")
        }
        info?.fields?.firstOrNull()?.let { summaries.addItem(it.name to "Count", "Count of rows", false) }
    }

    private fun label(field: FieldInfo) = field.caption?.takeIf { it.isNotBlank() }?.let { "$it (${field.name})" } ?: field.name

    private fun checked(list: CheckBoxList<FieldInfo>): List<FieldInfo> =
        (0 until list.itemsCount).mapNotNull { i -> list.getItemAt(i)?.takeIf { list.isItemSelected(i) } }

    override fun createCenterPanel(): JComponent {
        fun step(text: String, body: JComponent) = JPanel(BorderLayout(0, JBUI.scale(4))).apply {
            add(JBLabel(text).apply { font = font.deriveFont(java.awt.Font.BOLD) }, BorderLayout.NORTH)
            add(body, BorderLayout.CENTER)
        }
        val top = JPanel(GridLayout(1, 2, JBUI.scale(12), 0)).apply {
            add(step("1. Data source", source))
            add(step("Title", titleField))
        }
        val lists = JPanel(GridLayout(1, 3, JBUI.scale(12), 0)).apply {
            add(step("2. Fields (detail columns)", JBScrollPane(fields)))
            add(step("3. Group by (outer first)", JBScrollPane(groups)))
            add(step("4. Summaries (group and report footers)", JBScrollPane(summaries)))
        }
        val options = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            add(JBLabel("5. Page").apply { font = font.deriveFont(java.awt.Font.BOLD) })
            add(landscape)
            add(pageNumbers)
            add(zebra)
        }
        return JPanel(BorderLayout(0, JBUI.scale(10))).apply {
            add(top, BorderLayout.NORTH)
            add(lists, BorderLayout.CENTER)
            add(options, BorderLayout.SOUTH)
            preferredSize = Dimension(JBUI.scale(760), JBUI.scale(460))
        }
    }

    override fun doOKAction() {
        val info = selected() ?: return
        val picked = checked(fields)
        val grouped = checked(groups)
        val sums = (0 until summaries.itemsCount).mapNotNull { i -> summaries.getItemAt(i)?.takeIf { summaries.isItemSelected(i) } }
            .groupBy({ it.first }, { it.second })
        choices = WizardChoices(info.name, titleField.text.trim(), picked.filter { f -> grouped.none { it.name == f.name } }, grouped, sums, landscape.isSelected, pageNumbers.isSelected, zebra.isSelected)
        super.doOKAction()
    }
}

/** Sihirbazın seçimlerinden raporun kökü (JSON ağacı). */
internal object ReportWizardBuilder {
    fun build(choices: WizardChoices, name: String?): MutableMap<String, Any?> {
        val page = linkedMapOf<String, Any?>("size" to "A4", "orientation" to if (choices.landscape) "Landscape" else "Portrait")
        val width = (if (choices.landscape) 297.0 else 210.0) - 30.0
        val columns = choices.fields.ifEmpty { listOf(FieldInfo("", "String", null)) }
        val columnWidth = mm(width / columns.size)
        fun caption(field: FieldInfo) = field.caption?.takeIf { it.isNotBlank() } ?: field.name.replaceFirstChar { it.uppercase() }
        fun format(field: FieldInfo) = when (field.type) {
            "Number" -> "N2"
            "Date" -> "d"
            else -> null
        }

        fun text(x: Double, y: Double, w: Double, value: String, configure: MutableMap<String, Any?>.() -> Unit = {}) =
            ReportModel.textItem(x, y, w, 6.0, value).apply(configure)

        /** Özet satırı: alanın sütununun altına (sütun yoksa sırayla). */
        fun summaryRow(prefix: String): ArrayList<Any?> {
            val items = arrayListOf<Any?>(text(0.0, 0.0, columnWidth, prefix) { put("bold", true) })
            var free = 0
            for ((field, kinds) in choices.summaries) {
                val column = columns.indexOfFirst { it.name == field }.takeIf { it >= 0 } ?: (++free).coerceAtMost(columns.size - 1)
                val expression = kinds.joinToString("  ") { kind -> if (kind == "Count") "{Count()}" else "{$kind([$field])}" }
                items.add(text(column * columnWidth, 0.0, columnWidth, expression) {
                    put("align", "Right")
                    put("bold", true)
                    if (kinds.none { it == "Count" }) put("format", "N2")
                })
            }
            return items
        }

        val root = linkedMapOf<String, Any?>()
        name?.let { root["name"] = it }
        root["title"] = choices.title.ifEmpty { null }
        root["dataSource"] = choices.source
        root["page"] = page
        if (choices.zebra) root["styles"] = linkedMapOf<String, Any?>("Zebra" to linkedMapOf<String, Any?>("background" to "#F3F4F6"))
        root["reportHeader"] = linkedMapOf<String, Any?>("height" to 12.0, "items" to arrayListOf<Any?>(
            text(0.0, 0.0, width, choices.title.ifEmpty { choices.source }) { put("height", 10.0); put("fontSize", 16.0); put("bold", true) },
        ))
        root["pageHeader"] = linkedMapOf<String, Any?>("height" to 7.0, "items" to ArrayList<Any?>(columns.mapIndexed { i, field ->
            text(i * columnWidth, 0.0, columnWidth, caption(field)) {
                put("bold", true)
                put("borderWidth", 0.5)
                put("borderSides", "Bottom")
                if (field.type == "Number") put("align", "Right")
                put("sortField", "[${field.name}]")
            }
        }))
        root["groups"] = ArrayList<Any?>(choices.groups.mapIndexed { level, group ->
            linkedMapOf<String, Any?>(
                "expression" to "[${group.name}]",
                "header" to linkedMapOf<String, Any?>("height" to 8.0, "items" to arrayListOf<Any?>(
                    text(level * 4.0, 1.0, width - level * 4.0, "${caption(group)}: {[${group.name}]}") {
                        put("bold", true)
                        put("fontSize", 10.0)
                        put("bookmark", "{[${group.name}]}")
                    },
                )),
                "footer" to if (choices.summaries.isEmpty()) null else linkedMapOf<String, Any?>("height" to 7.0, "items" to summaryRow("Total")),
            ).apply { if (this["footer"] == null) remove("footer") }
        })
        root["detail"] = linkedMapOf<String, Any?>("height" to 6.0, "items" to ArrayList<Any?>(columns.mapIndexed { i, field ->
            text(i * columnWidth, 0.0, columnWidth, if (field.name.isEmpty()) "" else "{[${field.name}]}") {
                format(field)?.let { put("format", it) }
                if (field.type == "Number") put("align", "Right")
            }
        })).apply { if (choices.zebra) put("evenStyle", "Zebra") }
        if (choices.summaries.isNotEmpty())
            root["reportFooter"] = linkedMapOf<String, Any?>("height" to 8.0, "items" to summaryRow("Grand total"))
        if (choices.pageNumbers)
            root["pageFooter"] = linkedMapOf<String, Any?>("height" to 6.0, "items" to arrayListOf<Any?>(
                linkedMapOf("type" to "pageinfo", "x" to width - 50.0, "y" to 0.0, "width" to 50.0, "height" to 6.0, "kind" to "NumberOfTotal", "align" to "Right"),
            ))
        root.entries.removeIf { it.value == null }
        return root
    }
}
