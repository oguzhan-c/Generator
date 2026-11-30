// ReportProperties.kt: Property Grid: seçili öğenin, bandın ya da raporun ayarları, kategorilere ayrılmış (ağaçta doğrudan değiştirilir).
package com.canfx.canfxgen.report

import com.intellij.openapi.ui.ComboBox
import com.intellij.ui.BooleanTableCellRenderer
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBTextField
import com.intellij.ui.table.JBTable
import java.awt.Color
import java.awt.Component
import java.awt.Font
import javax.swing.DefaultCellEditor
import javax.swing.JTable
import javax.swing.table.AbstractTableModel
import javax.swing.table.DefaultTableCellRenderer
import javax.swing.table.TableCellEditor
import javax.swing.table.TableCellRenderer

/** Özelliğin türü: değerin nasıl gösterilip yazılacağı. */
internal enum class PropertyKind { Number, OptionalNumber, Bool, Text, OptionalText, Choice, OptionalChoice }

/**
 * Bir özellik: [target] nesnesindeki [key]. [read] / [write] verilirse değer özel çevrilir (ör. Matrix'in gruplarını
 * "kategori; yıl" diye yazmak). [category] Property Grid'deki grup (Data, Appearance, Layout, Behavior ...).
 */
internal class PropertySpec(
    val label: String,
    val target: MutableMap<String, Any?>,
    val key: String,
    val kind: PropertyKind,
    val default: Any? = null,
    val options: List<String> = emptyList(),
    val read: (() -> String)? = null,
    val write: ((String) -> Unit)? = null,
    val category: String = "Misc",
    val expression: ExpressionMode = ExpressionMode.None,
    /** Biçim dizesi: "…" düğmesi Format String düzenleyicisini açar. */
    val formatEditor: Boolean = false,
    /** Açıklama (Property Grid'in altındaki kutu); boşsa JSON anahtarı gösterilir. */
    val description: String? = null,
    /** Yazı tipi ailesi: "…" düğmesi Google Fonts seçicisini açar. */
    val fontEditor: Boolean = false,
) {
    /** Değer varsayılandan farklı mı (Property Grid'de kalın gösterilir). */
    val changed: Boolean
        get() = if (read != null) false else target[key].let { it != null && it != default && !(it is Number && default is Number && it.toDouble() == default.toDouble()) }
}

/**
 * Property Grid (DevExpress'teki gibi): kategoriler sabit sırayla başlık satırı olarak, altında ad / değer. Değer
 * değişince [onChange] çağrılır (dosyaya yazılır).
 */
internal class PropertyTable(
    private val onChange: (String) -> Unit,
    private val openExpression: (PropertySpec, String) -> String?,
    /** Yazı tipi seçici (Google Fonts); yoksa aile adı elle yazılır. */
    private val pickFont: ((String) -> String?)? = null,
) : JBTable() {
    /** Satır: kategori başlığı (String) ya da özellik. */
    private var rows: List<Any> = emptyList()
    private var specs: List<PropertySpec> = emptyList()

    /** Alfabetik görünüm (DevExpress'teki A-Z düğmesi): kategori başlıkları olmadan, ada göre sıralı. */
    var alphabetical = false
        set(value) {
            field = value
            show(specs)
        }

    /** Arama: adında ya da kategorisinde geçenler (büyük/küçük harf duyarsız). */
    var filter = ""
        set(value) {
            field = value
            show(specs)
        }

    /** Seçili satırın özelliği (açıklama kutusu için). */
    val selectedSpec: PropertySpec?
        get() = rows.getOrNull(selectedRow) as? PropertySpec

    private val tableModel = object : AbstractTableModel() {
        override fun getRowCount() = rows.size
        override fun getColumnCount() = 2
        override fun getColumnName(column: Int) = if (column == 0) "Property" else "Value"
        override fun isCellEditable(row: Int, column: Int) = column == 1 && rows[row] is PropertySpec

        override fun getValueAt(row: Int, column: Int): Any? {
            val spec = rows[row] as? PropertySpec ?: return if (column == 0) rows[row] else ""
            if (column == 0) return spec.label
            spec.read?.let { val text = it(); return if (spec.kind == PropertyKind.Bool) text.toBoolean() else text }
            val value = spec.target[spec.key] ?: spec.default
            return when (spec.kind) {
                PropertyKind.Bool -> value as? Boolean ?: false
                PropertyKind.Number, PropertyKind.OptionalNumber -> (value as? Number)?.let { ReportJson.number(it.toDouble()) } ?: ""
                else -> value?.toString() ?: ""
            }
        }

        override fun setValueAt(value: Any?, row: Int, column: Int) {
            val spec = rows[row] as? PropertySpec ?: return
            val text = value?.toString()?.trim() ?: ""
            if (spec.write != null) {
                spec.write?.invoke(text)
            } else {
                val converted: Any? = when (spec.kind) {
                    PropertyKind.Bool -> value as? Boolean ?: text.toBoolean()
                    PropertyKind.Number -> text.replace(',', '.').toDoubleOrNull() ?: return
                    PropertyKind.OptionalNumber -> if (text.isEmpty()) null else text.replace(',', '.').toDoubleOrNull() ?: return
                    PropertyKind.OptionalText, PropertyKind.OptionalChoice -> text.ifEmpty { null }
                    PropertyKind.Text, PropertyKind.Choice -> text
                }
                if (spec.target[spec.key] == converted) return
                spec.target[spec.key] = converted
            }
            fireTableRowsUpdated(row, row)
            onChange(spec.label)
        }
    }

    private val headerRenderer = object : DefaultTableCellRenderer() {
        override fun getTableCellRendererComponent(table: JTable, value: Any?, isSelected: Boolean, hasFocus: Boolean, row: Int, column: Int): Component {
            super.getTableCellRendererComponent(table, if (column == 0) value else "", false, false, row, column)
            font = font.deriveFont(Font.BOLD)
            background = JBColor(Color(0xEEF0F3), Color(0x3A3D41))
            return this
        }
    }

    init {
        model = tableModel
        setShowGrid(true)
        gridColor = JBColor(Color(0xE3E5E8), Color(0x45484D))
        columnModel.getColumn(0).preferredWidth = 120
        columnModel.getColumn(1).preferredWidth = 160
        putClientProperty("terminateEditOnFocusLost", true)
    }

    fun show(specs: List<PropertySpec>) {
        if (isEditing) cellEditor?.stopCellEditing()
        this.specs = specs
        val needle = filter.trim()
        val visible = if (needle.isEmpty()) specs else specs.filter { it.label.contains(needle, ignoreCase = true) || it.category.contains(needle, ignoreCase = true) || it.key.contains(needle, ignoreCase = true) }
        rows = if (alphabetical) visible.sortedBy { it.label.lowercase() } else buildList {
            for ((category, items) in visible.groupBy { it.category }.toSortedMap(compareBy<String>({ CATEGORIES.indexOf(it).let { i -> if (i < 0) 99 else i } }, { it }))) {
                add(category)
                addAll(items)
            }
        }
        tableModel.fireTableDataChanged()
    }

    /** Sürükleme sırasında X / Y / genişlik değerleri canlı yenilensin. */
    fun refreshValues() {
        if (!isEditing && rows.isNotEmpty()) tableModel.fireTableRowsUpdated(0, rows.size - 1)
    }

    override fun getCellEditor(row: Int, column: Int): TableCellEditor {
        val spec = rows.getOrNull(row) as? PropertySpec ?: return super.getCellEditor(row, column)
        if (spec.expression != ExpressionMode.None) return ExpressionCellEditor(spec)
        if (spec.formatEditor) return FormatCellEditor()
        if (spec.fontEditor && pickFont != null) return FontCellEditor(pickFont)
        if (spec.kind in setOf(PropertyKind.Text, PropertyKind.OptionalText) && spec.read == null && ReportPropertySpecs.isColor(spec.key)) return ColorCellEditor(spec)
        return when (spec.kind) {
            PropertyKind.Bool -> DefaultCellEditor(JBCheckBox())
            PropertyKind.Choice, PropertyKind.OptionalChoice -> DefaultCellEditor(ComboBox((if (spec.kind == PropertyKind.OptionalChoice) listOf("") else emptyList<String>()).plus(spec.options).toTypedArray()))
            else -> DefaultCellEditor(JBTextField())
        }
    }

    override fun getCellRenderer(row: Int, column: Int): TableCellRenderer {
        val entry = rows.getOrNull(row)
        return when {
            entry is String -> headerRenderer
            column == 1 && (entry as? PropertySpec)?.kind == PropertyKind.Bool -> BooleanTableCellRenderer()
            (entry as? PropertySpec)?.changed == true -> changedRenderer
            else -> super.getCellRenderer(row, column)
        }
    }

    /** Varsayılandan farklı değer: ad ve değer kalın (DevExpress'teki gibi). */
    private val changedRenderer = object : DefaultTableCellRenderer() {
        override fun getTableCellRendererComponent(table: JTable, value: Any?, isSelected: Boolean, hasFocus: Boolean, row: Int, column: Int): Component {
            super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column)
            font = font.deriveFont(Font.BOLD)
            return this
        }
    }

    /** İfade alanı: metin kutusu + "…" düğmesi (Expression Editor). */
    private inner class ExpressionCellEditor(private val spec: PropertySpec) : javax.swing.AbstractCellEditor(), TableCellEditor {
        private val field = JBTextField()
        private val panel = javax.swing.JPanel(java.awt.BorderLayout()).apply {
            add(field, java.awt.BorderLayout.CENTER)
            add(javax.swing.JButton("…").apply {
                margin = com.intellij.util.ui.JBUI.insets(0, 4)
                toolTipText = "Expression Editor"
                addActionListener {
                    openExpression(spec, field.text)?.let {
                        field.text = it
                        stopCellEditing()
                    }
                }
            }, java.awt.BorderLayout.EAST)
        }

        override fun getCellEditorValue(): Any = field.text

        override fun getTableCellEditorComponent(table: JTable, value: Any?, isSelected: Boolean, row: Int, column: Int): Component {
            field.text = value?.toString() ?: ""
            return panel
        }
    }

    /** Renk alanı (#RRGGBB): metin kutusu + renk seçici. */
    private inner class ColorCellEditor(private val spec: PropertySpec) : javax.swing.AbstractCellEditor(), TableCellEditor {
        private val field = JBTextField()
        private val panel = javax.swing.JPanel(java.awt.BorderLayout()).apply {
            add(field, java.awt.BorderLayout.CENTER)
            add(javax.swing.JButton("■").apply {
                margin = com.intellij.util.ui.JBUI.insets(0, 4)
                toolTipText = "Choose color"
                addActionListener {
                    val current = runCatching { java.awt.Color.decode(field.text.trim()) }.getOrNull() ?: java.awt.Color.BLACK
                    javax.swing.JColorChooser.showDialog(this@PropertyTable, spec.label, current)?.let { chosen ->
                        field.text = String.format("#%02X%02X%02X", chosen.red, chosen.green, chosen.blue)
                        stopCellEditing()
                    }
                }
            }, java.awt.BorderLayout.EAST)
        }

        override fun getCellEditorValue(): Any = field.text

        override fun getTableCellEditorComponent(table: JTable, value: Any?, isSelected: Boolean, row: Int, column: Int): Component {
            field.text = value?.toString() ?: ""
            return panel
        }
    }

    /** Biçim alanı: metin kutusu + "…" düğmesi (Format String Editor). */
    private inner class FormatCellEditor : javax.swing.AbstractCellEditor(), TableCellEditor {
        private val field = JBTextField()
        private val panel = javax.swing.JPanel(java.awt.BorderLayout()).apply {
            add(field, java.awt.BorderLayout.CENTER)
            add(javax.swing.JButton("…").apply {
                margin = com.intellij.util.ui.JBUI.insets(0, 4)
                toolTipText = "Format String Editor"
                addActionListener {
                    val dialog = ReportFormatDialog(field.text.trim())
                    if (dialog.showAndGet()) {
                        field.text = dialog.result
                        stopCellEditing()
                    }
                }
            }, java.awt.BorderLayout.EAST)
        }

        override fun getCellEditorValue(): Any = field.text

        override fun getTableCellEditorComponent(table: JTable, value: Any?, isSelected: Boolean, row: Int, column: Int): Component {
            field.text = value?.toString() ?: ""
            return panel
        }
    }

    /** Yazı tipi alanı: metin kutusu + "…" düğmesi (Google Fonts seçicisi). */
    private inner class FontCellEditor(private val pick: (String) -> String?) : javax.swing.AbstractCellEditor(), TableCellEditor {
        private val field = JBTextField()
        private val panel = javax.swing.JPanel(java.awt.BorderLayout()).apply {
            add(field, java.awt.BorderLayout.CENTER)
            add(javax.swing.JButton("…").apply {
                margin = com.intellij.util.ui.JBUI.insets(0, 4)
                toolTipText = "Choose a font (Google Fonts)"
                addActionListener {
                    pick(field.text.trim())?.let {
                        field.text = it
                        stopCellEditing()
                    }
                }
            }, java.awt.BorderLayout.EAST)
        }

        override fun getCellEditorValue(): Any = field.text

        override fun getTableCellEditorComponent(table: JTable, value: Any?, isSelected: Boolean, row: Int, column: Int): Component {
            field.text = value?.toString() ?: ""
            return panel
        }
    }

    private companion object {
        val CATEGORIES = listOf("Data", "Values", "Values from data source", "Appearance", "Axes", "Layout", "Behavior", "Editing", "Navigation", "Expressions", "Page", "Watermark", "Export", "Detail Report", "Group", "Columns", "Misc")
    }
}

/** Seçime göre özellik listeleri (kategorili). */
internal object ReportPropertySpecs {
    /**
     * Çoklu seçim: birincil öğenin özelliklerinden bütün seçili öğelerde (aynı ad ve anahtarla) bulunanlar. Değer hepsinde
     * aynıysa gösterilir, değilse boş; yazılan değer hepsine uygulanır. Özel okunan / yazılan özellikler (liste, ifade
     * sözlüğü) dışarıda kalır.
     */
    fun multi(items: List<MutableMap<String, Any?>>, styles: List<String> = emptyList()): List<PropertySpec> {
        if (items.isEmpty()) return emptyList()
        val lists = items.map { item(it, styles).filter { spec -> spec.read == null && spec.write == null && spec.key != "name" } }
        return lists.last().filter { spec -> lists.all { list -> list.any { it.key == spec.key && it.label == spec.label } } }.map { spec ->
            fun valueOf(target: Map<String, Any?>) = target[spec.key] ?: spec.default
            PropertySpec(
                spec.label, spec.target, spec.key, spec.kind, spec.default, spec.options, category = spec.category, expression = spec.expression,
                formatEditor = spec.formatEditor, description = "${spec.description ?: spec.key} (${items.size} items)",
                read = {
                    val values = items.map(::valueOf)
                    if (values.distinct().size == 1) values.first()?.let { if (it is Number) ReportJson.number(it.toDouble()) else it.toString() } ?: "" else ""
                },
                write = { text ->
                    val converted: Any? = when (spec.kind) {
                        PropertyKind.Bool -> text.toBoolean()
                        PropertyKind.Number -> text.replace(',', '.').toDoubleOrNull()
                        PropertyKind.OptionalNumber -> if (text.isEmpty()) null else text.replace(',', '.').toDoubleOrNull()
                        PropertyKind.OptionalText, PropertyKind.OptionalChoice -> text.ifEmpty { null }
                        PropertyKind.Text, PropertyKind.Choice -> text
                    }
                    if (converted != null || spec.kind != PropertyKind.Number) {
                        for (target in items) {
                            if (converted == null) target.remove(spec.key) else target[spec.key] = converted
                        }
                    }
                },
            )
        }
    }

    /** Üç durumlu (boş / true / false) mantıksal değer: boşsa öğenin değeri geçerli. */
    private fun triState(target: MutableMap<String, Any?>, label: String, key: String) = PropertySpec(
        label, target, key, PropertyKind.OptionalChoice, options = listOf("true", "false"), category = "Appearance",
        read = { (target[key] as? Boolean)?.toString() ?: "" },
        write = { text -> if (text.isEmpty()) target.remove(key) else target[key] = text.toBoolean() },
    )

    /** Adlı biçimin (styles) değerleri: boş bırakılan öğenin ya da varsayılanın değerini kullanır. */
    /** Parametre (Edit Parameters diyaloğu): tip, başlık, varsayılan, çok değer, seçenekler ve kaynaktan seçenekler (lookup). */
    fun parameter(parameter: MutableMap<String, Any?>, fields: List<String>, sources: List<String>): List<PropertySpec> {
        fun lookup(): MutableMap<String, Any?> = parameter["lookup"].mutableObj() ?: linkedMapOf<String, Any?>().also { parameter["lookup"] = it }
        fun lookupSpec(label: String, key: String, kind: PropertyKind, options: List<String> = emptyList(), expression: ExpressionMode = ExpressionMode.None) = PropertySpec(
            label, parameter, "lookup", kind, options = options, category = "Values from data source", expression = expression,
            read = { parameter["lookup"].mutableObj()?.text(key) ?: "" },
            write = { text ->
                if (text.isEmpty()) parameter["lookup"].mutableObj()?.remove(key) else lookup()[key] = text
                // Değer alanı yoksa lookup anlamsız: kaldırılır.
                if (parameter["lookup"].mutableObj()?.text("valueField").isNullOrBlank()) parameter.remove("lookup")
            },
        )
        return listOf(
            spec("Data", "Name", parameter, "name", PropertyKind.Text),
            spec("Data", "Type", parameter, "type", PropertyKind.Choice, "String", listOf("String", "Number", "Date", "Boolean")),
            spec("Data", "Number kind", parameter, "numberKind", PropertyKind.OptionalChoice, options = listOf("Decimal", "Integer", "Float")),
            spec("Data", "Default value", parameter, "defaultValue", PropertyKind.OptionalText),
            spec("Data", "Default (expression)", parameter, "defaultExpression", PropertyKind.OptionalText, expression = ExpressionMode.Expression),
            spec("Data", "Date range", parameter, "range", PropertyKind.Bool, false),
            spec("Data", "Default range", parameter, "defaultRange", PropertyKind.OptionalChoice, options = listOf(
                "Today", "Yesterday", "ThisWeek", "LastWeek", "ThisMonth", "LastMonth", "ThisQuarter", "LastQuarter", "ThisYear", "LastYear",
                "Last7Days", "Last30Days", "MonthToDate", "YearToDate")),
            spec("Appearance", "Caption", parameter, "caption", PropertyKind.OptionalText),
            spec("Appearance", "Description", parameter, "description", PropertyKind.OptionalText),
            spec("Behavior", "Multi-value", parameter, "multiValue", PropertyKind.Bool, false),
            spec("Behavior", "Allow null", parameter, "allowNull", PropertyKind.Bool, false),
            spec("Behavior", "Hidden", parameter, "hidden", PropertyKind.Bool, false),
            spec("Behavior", "Validate values", parameter, "validateValues", PropertyKind.Bool, true),
            PropertySpec("Max values", parameter, "maxValues", PropertyKind.OptionalNumber, category = "Behavior",
                read = { (parameter["maxValues"] as? Number)?.toInt()?.toString() ?: "" },
                write = { text -> val n = text.toIntOrNull(); if (n == null) parameter.remove("maxValues") else parameter["maxValues"] = n }),
            PropertySpec("Static values (value=Label; …)", parameter, "options", PropertyKind.Text, category = "Values",
                read = {
                    parameter["options"].mutableArr().orEmpty().mapNotNull { it.mutableObj() }
                        .joinToString("; ") { o -> "${o["value"] ?: ""}" + (o.text("label")?.let { "=$it" } ?: "") }
                },
                write = { text ->
                    val options = text.split(';').map { it.trim() }.filter { it.isNotEmpty() }.map { part ->
                        linkedMapOf<String, Any?>("value" to part.substringBefore('=').trim()).apply {
                            part.substringAfter('=', "").trim().takeIf { it.isNotEmpty() }?.let { put("label", it) }
                        }
                    }
                    if (options.isEmpty()) parameter.remove("options") else parameter["options"] = ArrayList<Any?>(options)
                }),
            lookupSpec("Value field", "valueField", PropertyKind.OptionalChoice, fields),
            lookupSpec("Label field", "labelField", PropertyKind.OptionalChoice, fields),
            lookupSpec("Data source (empty: report's)", "dataSource", PropertyKind.OptionalChoice, sources),
            lookupSpec("Filter (cascading: ?other)", "filterExpression", PropertyKind.OptionalText, expression = ExpressionMode.Expression),
        )
    }

    fun style(style: MutableMap<String, Any?>): List<PropertySpec> = listOf(
        spec("Appearance", "Font size (pt)", style, "fontSize", PropertyKind.OptionalNumber),
        triState(style, "Bold", "bold"),
        triState(style, "Italic", "italic"),
        spec("Appearance", "Fore color", style, "color", PropertyKind.OptionalText),
        spec("Appearance", "Back color", style, "background", PropertyKind.OptionalText),
        spec("Appearance", "Text align", style, "align", PropertyKind.OptionalChoice, options = aligns),
        spec("Appearance", "Vertical align", style, "verticalAlign", PropertyKind.OptionalChoice, options = verticalAligns),
        spec("Appearance", "Border width (pt)", style, "borderWidth", PropertyKind.OptionalNumber),
        spec("Appearance", "Border color", style, "borderColor", PropertyKind.OptionalText),
        spec("Appearance", "Borders", style, "borderSides", PropertyKind.OptionalText),
        spec("Layout", "Padding (mm)", style, "padding", PropertyKind.OptionalNumber),
        spec("Appearance", "Font family", style, "fontFamily", PropertyKind.OptionalText),
    )

    /**
     * Özellik ifadesi (Expression Bindings): `bindings` sözlüğünde [key] → ifade. Boş bırakılırsa anahtar (ve boş kalan
     * sözlük) silinir; değer satıra göre motorda hesaplanır.
     */
    private fun binding(target: MutableMap<String, Any?>, key: String, label: String = key) = PropertySpec(
        label, target, "bindings", PropertyKind.OptionalText, category = "Expressions", expression = ExpressionMode.Expression,
        read = { target["bindings"].mutableObj()?.entries?.firstOrNull { it.key.equals(key, ignoreCase = true) }?.value?.toString() ?: "" },
        write = { text ->
            val map = target["bindings"].mutableObj() ?: linkedMapOf<String, Any?>().also { target["bindings"] = it }
            map.keys.filter { it.equals(key, ignoreCase = true) }.forEach { map.remove(it) }
            if (text.isNotEmpty()) map[key] = text
            if (map.isEmpty()) target.remove("bindings")
        },
    )

    /** Tam sayı seçimi (ör. açı 0 / 90 / 180 / 270); dosyada sayı olarak. */
    private fun intChoice(category: String, label: String, target: MutableMap<String, Any?>, key: String, options: List<Int>) = PropertySpec(
        label, target, key, PropertyKind.Choice, options = options.map { it.toString() }, category = category,
        read = { ((target[key] as? Number)?.toInt() ?: 0).toString() },
        write = { text -> text.toIntOrNull()?.let { if (it == 0) target.remove(key) else target[key] = it } },
    )

    private val aligns = listOf("Left", "Center", "Right")
    private val verticalAligns = listOf("Top", "Middle", "Bottom")
    private val aggregates = listOf("Sum", "Count", "CountDistinct", "Average", "Min", "Max", "Median", "Percentile", "StdDev", "Var", "ApproxCountDistinct", "ApproxMedian", "ApproxPercentile")

    private fun spec(
        category: String, label: String, target: MutableMap<String, Any?>, key: String, kind: PropertyKind, default: Any? = null,
        options: List<String> = emptyList(), expression: ExpressionMode = ExpressionMode.None, format: Boolean = false,
    ) = PropertySpec(label, target, key, kind, default, options, category = category, expression = expression, formatEditor = format, fontEditor = isFont(key))

    /** Yazı tipi ailesi özelliği mi (Google Fonts seçicisi gösterilir). */
    private fun isFont(key: String): Boolean = key == "font" || key == "fontFamily"

    /** Düzenlenebilir alan (EditOptions): önizlemede girdi, PDF'te form alanı. Kapatılınca nesne silinir. */
    private fun editOptions(item: MutableMap<String, Any?>, checkBox: Boolean): List<PropertySpec> {
        fun options(): MutableMap<String, Any?>? = item["editOptions"].mutableObj()

        // Alt ayar: değer yazılınca nesne (dolayısıyla düzenleme) açılır; boşaltınca yalnızca o anahtar silinir.
        fun field(label: String, key: String, kind: PropertyKind) = PropertySpec(label, item, "editOptions", kind, category = "Editing",
            description = "editOptions.$key",
            read = { options()?.get(key)?.toString() ?: if (kind == PropertyKind.Bool) "false" else "" },
            write = write@{ text ->
                val value: Any? = if (kind == PropertyKind.Bool) text.toBoolean().takeIf { it } else text.ifEmpty { null }
                val target = options() ?: (if (value == null) return@write else linkedMapOf<String, Any?>().also { item["editOptions"] = it })
                if (value == null) target.remove(key) else target[key] = value
            })

        return buildList {
            add(PropertySpec("Editable in preview", item, "editOptions", PropertyKind.Bool, category = "Editing", description = "editOptions.enabled",
                read = { (options()?.let { it["enabled"] as? Boolean ?: true } ?: false).toString() },
                write = { text ->
                    if (text.toBoolean()) (options() ?: linkedMapOf<String, Any?>().also { item["editOptions"] = it }).remove("enabled")
                    else item.remove("editOptions")
                }))
            add(field("Field id (empty: item name)", "id", PropertyKind.OptionalText))
            if (checkBox) add(field("Group id (radio buttons)", "groupId", PropertyKind.OptionalText))
            add(field("Read only", "readOnly", PropertyKind.Bool))
        }
    }

    private val operators = listOf(
        "Equal", "NotEqual", "LessThan", "LessThanOrEqual", "GreaterThan", "GreaterThanOrEqual", "Between", "In", "NotIn",
        "Contains", "StartsWith", "IsNull", "IsNotNull",
    )

    /**
     * Yapılandırılmış filtreler (ReportFilter): `alan İşleç değer, değer` ya da parametreye bağlı `alan İşleç ?parametre`,
     * noktalı virgülle ayrılır: `status In Paid, Shipped; amount Between 10, 100; region Equal ?bolge; note IsNull`.
     * Sayı ve true / false değerler türüyle yazılır; tanınmayan işleç satırı atılır.
     */
    private fun filters(root: MutableMap<String, Any?>) = PropertySpec(
        "Filters (field Operator value, …; field Operator ?param)", root, "filters", PropertyKind.OptionalText, category = "Data",
        description = "filters: ${operators.joinToString(", ")}",
        read = {
            root["filters"].mutableArr().orEmpty().mapNotNull { it.mutableObj() }.joinToString("; ") { filter ->
                val values = filter.text("parameter")?.let { "?$it" }
                    ?: filter["values"].mutableArr().orEmpty().joinToString(", ") { v -> if (v is Number) ReportJson.number(v.toDouble()) else v.toString() }
                listOf(filter.text("field") ?: "", filter.text("operator") ?: "Equal", values).filter { it.isNotEmpty() }.joinToString(" ")
            }
        },
        write = { text ->
            val parsed = text.split(';').map { it.trim() }.filter { it.isNotEmpty() }.mapNotNull { part ->
                val words = part.split(Regex("""\s+"""), limit = 3)
                val operator = operators.firstOrNull { it.equals(words.getOrNull(1), ignoreCase = true) } ?: return@mapNotNull null
                val rest = words.getOrNull(2)?.trim().orEmpty()
                linkedMapOf<String, Any?>("field" to words[0], "operator" to operator).apply {
                    if (rest.startsWith("?")) {
                        put("values", arrayListOf<Any?>())
                        put("parameter", rest.removePrefix("?").trim())
                    } else {
                        put("values", ArrayList<Any?>(rest.split(',').map { it.trim() }.filter { it.isNotEmpty() }.map { value ->
                            value.toBooleanStrictOrNull() ?: value.toDoubleOrNull() ?: value.removeSurrounding("'")
                        }))
                    }
                }
            }
            if (parsed.isEmpty()) root.remove("filters") else root["filters"] = ArrayList<Any?>(parsed)
        },
    )

    /** Raporun kendisi (seçim yok): ad, başlık, kaynak, kültür, sayfa. */
    fun report(model: ReportModel, sources: List<String>, reports: List<String> = emptyList()): List<PropertySpec> {
        val root = model.root
        val page = model.page
        return listOf(
            spec("Data", "Data source", root, "dataSource", PropertyKind.OptionalChoice, options = sources),
            spec("Data", "Filter (expression)", root, "filterExpression", PropertyKind.OptionalText, expression = ExpressionMode.Expression),
            filters(root),
            spec("Misc", "Name", root, "name", PropertyKind.OptionalText),
            PropertySpec("Base report (inherit from)", root, "baseReport", PropertyKind.OptionalChoice, options = reports, category = "Misc",
                description = "baseReport: this report is a copy of the base report; only what is changed here is written over it"),
            spec("Misc", "Title", root, "title", PropertyKind.OptionalText),
            spec("Misc", "Measure unit (rulers)", root, "unit", PropertyKind.Choice, "Millimeter", listOf("Millimeter", "Centimeter", "Inch", "HundredthsOfAnInch", "TenthsOfAMillimeter", "Pixel")),
            spec("Misc", "Culture", root, "culture", PropertyKind.OptionalText),
            spec("Misc", "Right to left (empty: from culture)", root, "rightToLeft", PropertyKind.OptionalChoice, options = listOf("true", "false")),
            nested("Appearance", "Report font size (inherited)", root, listOf("defaultStyle"), "fontSize", PropertyKind.OptionalNumber),
            nested("Appearance", "Report fore color (inherited)", root, listOf("defaultStyle"), "color", PropertyKind.OptionalText),
            nested("Appearance", "Report font family (inherited)", root, listOf("defaultStyle"), "fontFamily", PropertyKind.OptionalText),
            nested("Appearance", "Report bold (inherited)", root, listOf("defaultStyle"), "bold", PropertyKind.OptionalChoice, options = listOf("true", "false")),
            nested("Appearance", "Report italic (inherited)", root, listOf("defaultStyle"), "italic", PropertyKind.OptionalChoice, options = listOf("true", "false")),
            spec("Appearance", "Font family", root, "font", PropertyKind.OptionalText),
            spec("Page", "Paper", page, "size", PropertyKind.Choice, "A4", listOf("A4", "A3", "A5", "Letter", "Legal", "Custom")),
            spec("Page", "Orientation", page, "orientation", PropertyKind.Choice, "Portrait", listOf("Portrait", "Landscape")),
            spec("Page", "Width (Custom, mm)", page, "width", PropertyKind.Number, 0.0),
            spec("Page", "Height (Custom, mm)", page, "height", PropertyKind.Number, 0.0),
            spec("Page", "Margin left", page, "marginLeft", PropertyKind.Number, 15.0),
            spec("Page", "Margin top", page, "marginTop", PropertyKind.Number, 15.0),
            spec("Page", "Margin right", page, "marginRight", PropertyKind.Number, 15.0),
            spec("Page", "Margin bottom", page, "marginBottom", PropertyKind.Number, 15.0),
            spec("Page", "Page color", page, "color", PropertyKind.OptionalText),
            spec("Page", "Roll paper (page grows with content)", page, "rollPaper", PropertyKind.Bool, false),
            spec("Page", "Roll paper max length (mm)", page, "rollPaperMaxLength", PropertyKind.Number, 5000.0),
            spec("Appearance", "Style sheet", root, "styleSheet", PropertyKind.OptionalText),
        ) + watermark(root) + exportOptions(root)
    }

    /** Alt nesnedeki özellik (ör. watermark.text): değer yazılınca nesne oluşur, boşalınca silinir. */
    private fun nested(
        category: String, label: String, root: MutableMap<String, Any?>, path: List<String>, key: String, kind: PropertyKind, default: Any? = null,
        options: List<String> = emptyList(), expression: ExpressionMode = ExpressionMode.None,
    ): PropertySpec {
        fun find(): MutableMap<String, Any?>? = path.fold(root as MutableMap<String, Any?>?) { node, part -> node?.get(part).mutableObj() }
        fun ensure(): MutableMap<String, Any?> = path.fold(root) { node, part -> node[part].mutableObj() ?: linkedMapOf<String, Any?>().also { node[part] = it } }
        fun prune() {
            // Boş kalan alt nesneler silinir (içten dışa).
            for (depth in path.size downTo 1) {
                val parent = path.take(depth - 1).fold(root as MutableMap<String, Any?>?) { node, part -> node?.get(part).mutableObj() } ?: return
                if (parent[path[depth - 1]].mutableObj()?.isEmpty() == true) parent.remove(path[depth - 1])
            }
        }
        return PropertySpec(
            label, root, path.first(), kind, default, options, category = category, expression = expression, description = "${path.joinToString(".")}.$key",
            read = {
                val value = find()?.get(key) ?: default
                when (value) {
                    null -> if (kind == PropertyKind.Bool) "false" else ""
                    is Number -> ReportJson.number(value.toDouble())
                    else -> value.toString()
                }
            },
            write = { text ->
                val converted: Any? = when (kind) {
                    PropertyKind.Bool -> text.toBoolean().takeIf { it != default }
                    PropertyKind.Number, PropertyKind.OptionalNumber -> text.replace(',', '.').toDoubleOrNull()?.takeIf { it != default }
                    else -> if (options == listOf("true", "false")) text.toBooleanStrictOrNull() else text.ifEmpty { null }?.takeIf { it != default }
                }
                if (converted == null) find()?.remove(key) else ensure()[key] = converted
                prune()
            },
        )
    }

    private fun watermark(root: MutableMap<String, Any?>): List<PropertySpec> {
        val w = listOf("watermark")
        return listOf(
            nested("Watermark", "Text", root, w, "text", PropertyKind.OptionalText, expression = ExpressionMode.Template),
            nested("Watermark", "Color", root, w, "color", PropertyKind.OptionalText, "#D9D9D9"),
            nested("Watermark", "Font size (pt)", root, w, "fontSize", PropertyKind.Number, 64.0),
            nested("Watermark", "Bold", root, w, "bold", PropertyKind.Bool, true),
            nested("Watermark", "Angle", root, w, "angle", PropertyKind.Number, 45.0),
            nested("Watermark", "Image (base64 / report image name)", root, w, "image", PropertyKind.OptionalText),
            nested("Watermark", "Image sizing", root, w, "imageSizing", PropertyKind.Choice, "Zoom", listOf("Normal", "Stretch", "Zoom", "Squeeze")),
            nested("Watermark", "Show behind", root, w, "showBehind", PropertyKind.Bool, true),
            nested("Watermark", "Pages (1,3-5)", root, w, "pages", PropertyKind.OptionalText),
        )
    }

    private fun exportOptions(root: MutableMap<String, Any?>): List<PropertySpec> {
        val e = listOf("exportOptions")
        val pdf = listOf("exportOptions", "pdf")
        return listOf(
            nested("Export", "Page range (1,3-5)", root, e, "pageRange", PropertyKind.OptionalText),
            nested("Export", "PDF author", root, pdf, "author", PropertyKind.OptionalText),
            nested("Export", "PDF subject", root, pdf, "subject", PropertyKind.OptionalText),
            nested("Export", "PDF keywords", root, pdf, "keywords", PropertyKind.OptionalText),
            nested("Export", "PDF creator", root, pdf, "creator", PropertyKind.OptionalText),
            nested("Export", "PDF allow print", root, pdf, "allowPrint", PropertyKind.OptionalChoice, options = listOf("true", "false")),
            nested("Export", "PDF allow copy", root, pdf, "allowCopy", PropertyKind.OptionalChoice, options = listOf("true", "false")),
            nested("Export", "PDF allow modify", root, pdf, "allowModify", PropertyKind.OptionalChoice, options = listOf("true", "false")),
            nested("Export", "PDF show document map", root, pdf, "showDocumentMap", PropertyKind.OptionalChoice, options = listOf("true", "false")),
            nested("Export", "PDF allow annotations / forms", root, pdf, "allowAnnotations", PropertyKind.OptionalChoice, options = listOf("true", "false")),
            nested("Export", "HTML embed fonts", root, listOf("exportOptions", "html"), "embedFonts", PropertyKind.OptionalChoice, options = listOf("true", "false")),
            nested("Export", "CSV with BOM (Excel)", root, listOf("exportOptions", "csv"), "includeBom", PropertyKind.OptionalChoice, options = listOf("true", "false")),
            nested("Export", "Image resolution (dpi)", root, listOf("exportOptions", "image"), "resolution", PropertyKind.OptionalNumber),
            nested("Export", "Image JPEG quality (1-100)", root, listOf("exportOptions", "image"), "quality", PropertyKind.OptionalNumber),
            nested("Export", "Image single file", root, listOf("exportOptions", "image"), "singleFile", PropertyKind.OptionalChoice, options = listOf("true", "false")),
            nested("Export", "Image transparent (PNG)", root, listOf("exportOptions", "image"), "transparent", PropertyKind.OptionalChoice, options = listOf("true", "false")),
            nested("Export", "PDF/A-2b (archive; fonts must be embedded)", root, pdf, "pdfA", PropertyKind.OptionalChoice, options = listOf("true", "false")),
            nested("Export", "Tagged PDF / PDF/UA (accessible; fonts must be embedded)", root, pdf, "tagged", PropertyKind.OptionalChoice, options = listOf("true", "false")),
            nested("Export", "CSV separator (\\t: tab)", root, listOf("exportOptions", "csv"), "separator", PropertyKind.OptionalText),
            nested("Export", "Excel sheet name", root, listOf("exportOptions", "xlsx"), "sheetName", PropertyKind.OptionalText),
            nested("Export", "Excel sheet per page", root, listOf("exportOptions", "xlsx"), "sheetPerPage", PropertyKind.OptionalChoice, options = listOf("true", "false")),
            nested("Export", "Excel hyperlinks", root, listOf("exportOptions", "xlsx"), "exportHyperlinks", PropertyKind.OptionalChoice, options = listOf("true", "false")),
            nested("Export", "Excel grid lines", root, listOf("exportOptions", "xlsx"), "showGridLines", PropertyKind.OptionalChoice, options = listOf("true", "false")),
        )
    }

    /** Bant (ve grup bandıysa grubun ayarları). */
    fun band(model: ReportModel, ref: BandRef, styles: List<String> = emptyList(), sources: List<String> = emptyList()): List<PropertySpec> = buildList {
        val band = ref.band
        // Detay raporunun bandı: grup ve sütun ayarları alt raporun içinde, ilişki ayarları "Detail Report" kategorisinde.
        val detail = model.detailOf(ref.slot)
        val owner = detail?.second?.get("report").mutableObj()?.let { ReportModel(it) } ?: model
        val slot = detail?.third ?: ref.slot
        add(spec("Layout", "Height (mm)", band, "height", PropertyKind.Number, 10.0))
        Regex("""verticalBands\.(header|detail|total)""").matchEntire(slot)?.let { vertical ->
            model.root["verticalBands"].mutableObj()?.let { owner ->
                val key = vertical.groupValues[1]
                add(spec("Layout", "Column width (mm)", owner, "${key}Width", PropertyKind.Number, if (key == "header") 40.0 else 30.0))
            }
        }
        add(spec("Behavior", "Can grow", band, "canGrow", PropertyKind.Bool, true))
        add(spec("Behavior", "Can shrink", band, "canShrink", PropertyKind.Bool, false))
        add(spec("Behavior", "Keep together", band, "keepTogether", PropertyKind.Bool, true))
        add(spec("Behavior", "New page before", band, "pageBreakBefore", PropertyKind.Bool, false))
        add(spec("Behavior", "New page after", band, "pageBreakAfter", PropertyKind.Bool, false))
        add(spec("Behavior", "Visible (expression)", band, "visible", PropertyKind.OptionalText, expression = ExpressionMode.Expression))
        add(spec("Appearance", "Background", band, "background", PropertyKind.OptionalText))
        add(binding(band, "Background", "Background (expression)"))
        add(spec("Appearance", "Style (fonts inherited by items)", band, "style", PropertyKind.OptionalChoice, options = styles))
        add(spec("Appearance", "Border width (pt)", band, "borderWidth", PropertyKind.Number, 0.0))
        add(spec("Appearance", "Border color", band, "borderColor", PropertyKind.OptionalText))
        add(spec("Appearance", "Border style", band, "borderDash", PropertyKind.Choice, "Solid", DASHES))
        add(spec("Appearance", "Odd row style", band, "oddStyle", PropertyKind.OptionalChoice, options = styles))
        add(spec("Appearance", "Even row style", band, "evenStyle", PropertyKind.OptionalChoice, options = styles))
        if (slot == "detail" || slot.startsWith("groups[")) {
            add(spec("Behavior", "Drill-down control (item name)", band, "drillDownControl", PropertyKind.OptionalText))
            add(spec("Behavior", "Drill-down expanded", band, "drillDownExpanded", PropertyKind.Bool, false))
        }
        if (slot == "detail") add(spec("Behavior", "Fill empty space", band, "fillEmptySpace", PropertyKind.Bool, false))
        if (slot == "detail") {
            add(PropertySpec("Column count", band, "columnCount", PropertyKind.Number, 1.0, category = "Columns",
                read = { ((band["columnCount"] as? Number)?.toInt() ?: 1).toString() },
                write = { text -> text.toIntOrNull()?.let { if (it <= 1) band.remove("columnCount") else band["columnCount"] = it } }))
            add(spec("Columns", "Column width (mm, empty: auto)", band, "columnWidth", PropertyKind.OptionalNumber))
            add(spec("Columns", "Column spacing (mm)", band, "columnSpacing", PropertyKind.Number, 0.0))
            add(spec("Columns", "Direction", band, "columnDirection", PropertyKind.Choice, "AcrossThenDown", listOf("AcrossThenDown", "DownThenAcross")))
        }
        if (ref.page) {
            add(spec("Behavior", "Print on first page", band, "printOnFirstPage", PropertyKind.Bool, true))
            add(spec("Behavior", "Print on last page", band, "printOnLastPage", PropertyKind.Bool, true))
        }
        if (detail != null) {
            val entry = detail.second
            val report = entry["report"].mutableObj() ?: linkedMapOf<String, Any?>().also { entry["report"] = it }
            add(spec("Detail Report", "Name", entry, "name", PropertyKind.OptionalText))
            add(spec("Detail Report", "Data source", report, "dataSource", PropertyKind.OptionalChoice, options = sources))
            add(spec("Detail Report", "Data member (nested collection field)", entry, "dataMember", PropertyKind.OptionalText))
            add(spec("Detail Report", "Parent key (expression)", entry, "parentKey", PropertyKind.OptionalText, expression = ExpressionMode.Expression))
            add(spec("Detail Report", "Child key (child field / expression)", entry, "childKey", PropertyKind.OptionalText))
            add(spec("Detail Report", "Filter (child expression)", report, "filterExpression", PropertyKind.OptionalText))
            add(spec("Detail Report", "Print when empty", entry, "printWhenEmpty", PropertyKind.Bool, false))
        }
        Regex("""groups\[(\d+)]\..*""").matchEntire(slot)?.let { match ->
            owner.groups.getOrNull(match.groupValues[1].toInt()).mutableObj()?.let { group ->
                add(spec("Group", "Group by (expression)", group, "expression", PropertyKind.Text, expression = ExpressionMode.Expression))
                add(spec("Group", "Descending", group, "descending", PropertyKind.Bool, false))
                add(spec("Group", "Unsorted (keep data order)", group, "unsorted", PropertyKind.Bool, false))
                add(spec("Group", "Descending when (expression)", group, "descendingExpression", PropertyKind.OptionalText, expression = ExpressionMode.Expression))
                add(spec("Group", "Sort groups by (summary)", group, "sortExpression", PropertyKind.OptionalText, expression = ExpressionMode.Expression))
                add(spec("Group", "Sort groups descending", group, "sortDescending", PropertyKind.Bool, false))
                add(PropertySpec("Top N groups", group, "top", PropertyKind.OptionalNumber, category = "Group",
                    read = { (group["top"] as? Number)?.toInt()?.toString() ?: "" },
                    write = { text -> val n = text.toIntOrNull(); if (n == null) group.remove("top") else group["top"] = n }))
                add(spec("Group", "Keep group together", group, "keepTogether", PropertyKind.Bool, false))
                add(spec("Group", "New page per group", group, "pageBreakBefore", PropertyKind.Bool, false))
                add(spec("Group", "Repeat header on new page", group, "repeatHeader", PropertyKind.Bool, true))
                add(spec("Group", "Keep footer with last detail", group, "footerWithLastDetail", PropertyKind.Bool, false))
            }
        }
    }

    /** Öğe: ortak konum ve türüne göre ayarlar. */
    fun item(item: MutableMap<String, Any?>, styles: List<String> = emptyList()): List<PropertySpec> = buildList {
        add(spec("Misc", "Name", item, "name", PropertyKind.OptionalText))
        add(spec("Layout", "X (mm)", item, "x", PropertyKind.Number, 0.0))
        add(spec("Layout", "Y (mm)", item, "y", PropertyKind.Number, 0.0))
        add(spec("Layout", "Width (mm)", item, "width", PropertyKind.Number, 30.0))
        add(spec("Layout", "Height (mm)", item, "height", PropertyKind.Number, 6.0))
        add(spec("Behavior", "Visible (expression)", item, "visible", PropertyKind.OptionalText, expression = ExpressionMode.Expression))
        add(spec("Layout", "Anchor vertically", item, "anchorVertical", PropertyKind.Choice, "None", listOf("None", "Top", "Bottom", "Both")))
        add(spec("Behavior", "Can publish (export to files)", item, "canPublish", PropertyKind.Bool, true))
        add(spec("Appearance", "Style first (style beats own values)", item, "styleFirst", PropertyKind.Bool, false))
        add(spec("Accessibility", "Accessible description (alt text)", item, "accessibleDescription", PropertyKind.OptionalText))
        add(PropertySpec("Rules from rule sheet (name; …)", item, "ruleNames", PropertyKind.OptionalText, category = "Behavior",
            read = { item["ruleNames"].mutableArr().orEmpty().joinToString("; ") { it.toString() } },
            write = { text ->
                val names = text.split(';').map { it.trim() }.filter { it.isNotEmpty() }
                if (names.isEmpty()) item.remove("ruleNames") else item["ruleNames"] = ArrayList<Any?>(names)
            }))
        if (item.text("type") != "pagebreak") {
            add(spec("Navigation", "Bookmark", item, "bookmark", PropertyKind.OptionalText, expression = ExpressionMode.Template))
            add(PropertySpec("Bookmark level (empty: auto)", item, "bookmarkLevel", PropertyKind.OptionalNumber, category = "Navigation",
                read = { (item["bookmarkLevel"] as? Number)?.toInt()?.toString() ?: "" },
                write = { text -> val n = text.toIntOrNull(); if (n == null) item.remove("bookmarkLevel") else item["bookmarkLevel"] = n }))
            add(spec("Navigation", "Hyperlink (URL / #anchor)", item, "url", PropertyKind.OptionalText, expression = ExpressionMode.Template))
            add(spec("Navigation", "Anchor name", item, "anchor", PropertyKind.OptionalText, expression = ExpressionMode.Template))
            add(PropertySpec("Drill-through report", item, "drillThrough", PropertyKind.OptionalText, category = "Navigation",
                read = { item["drillThrough"].mutableObj()?.text("report") ?: "" },
                write = { text ->
                    if (text.isEmpty()) item.remove("drillThrough")
                    else (item["drillThrough"].mutableObj() ?: linkedMapOf<String, Any?>("parameters" to linkedMapOf<String, Any?>()).also { item["drillThrough"] = it })["report"] = text
                }))
            add(PropertySpec("Drill-through parameters (name=[expr]; …)", item, "drillThrough", PropertyKind.OptionalText, category = "Navigation",
                read = { item["drillThrough"].mutableObj()?.get("parameters").mutableObj().orEmpty().entries.joinToString("; ") { "${it.key}=${it.value}" } },
                write = { text ->
                    item["drillThrough"].mutableObj()?.let { target ->
                        target["parameters"] = LinkedHashMap<String, Any?>().apply {
                            text.split(';').map { it.trim() }.filter { '=' in it }.forEach { put(it.substringBefore('=').trim(), it.substringAfter('=').trim()) }
                        }
                    }
                }))
        }
        when (item.text("type")) {
            "line" -> {
                add(spec("Appearance", "Color", item, "color", PropertyKind.Text, "#000000"))
                add(spec("Appearance", "Thickness (pt)", item, "thickness", PropertyKind.Number, 0.5))
                add(spec("Appearance", "Line style", item, "dash", PropertyKind.Choice, "Solid", DASHES))
                add(binding(item, "Color"))
                add(binding(item, "BorderWidth", "Thickness"))
            }
            "rectangle" -> {
                add(spec("Appearance", "Fill", item, "fill", PropertyKind.OptionalText))
                add(spec("Appearance", "Border color", item, "borderColor", PropertyKind.OptionalText, "#000000"))
                add(spec("Appearance", "Border width (pt)", item, "borderWidth", PropertyKind.Number, 0.5))
                add(spec("Appearance", "Border style", item, "dash", PropertyKind.Choice, "Solid", DASHES))
                add(binding(item, "Fill"))
                add(binding(item, "BorderColor"))
                add(binding(item, "BorderWidth"))
            }
            "shape" -> {
                add(spec("Appearance", "Shape", item, "kind", PropertyKind.Choice, "Ellipse", listOf("Ellipse", "RoundedRectangle", "Triangle", "Diamond", "Polygon", "Star", "Arrow", "Cross")))
                add(spec("Appearance", "Fill", item, "fill", PropertyKind.OptionalText))
                add(spec("Appearance", "Border color", item, "borderColor", PropertyKind.OptionalText, "#000000"))
                add(spec("Appearance", "Border width (pt)", item, "borderWidth", PropertyKind.Number, 0.5))
                add(spec("Appearance", "Border style", item, "dash", PropertyKind.Choice, "Solid", DASHES))
                add(int(item, "Sides / points (polygon, star)", "sides", 5, "Appearance"))
                add(spec("Appearance", "Corner radius (mm)", item, "radius", PropertyKind.Number, 3.0))
                add(int(item, "Angle (degrees, counter-clockwise)", "angle", 0, "Appearance"))
                add(binding(item, "Fill"))
            }
            "comb" -> {
                add(spec("Data", "Text", item, "text", PropertyKind.Text, "", expression = ExpressionMode.Template))
                add(spec("Layout", "Cell width (mm)", item, "cellWidth", PropertyKind.Number, 5.0))
                add(spec("Layout", "Cell height (mm)", item, "cellHeight", PropertyKind.Number, 6.0))
                add(spec("Layout", "Cell spacing (mm)", item, "spacing", PropertyKind.Number, 0.0))
                add(spec("Appearance", "Font family", item, "fontFamily", PropertyKind.OptionalText))
                add(spec("Appearance", "Font size", item, "fontSize", PropertyKind.OptionalNumber))
                add(spec("Appearance", "Bold", item, "bold", PropertyKind.OptionalChoice, options = listOf("true", "false")))
                add(spec("Appearance", "Color", item, "color", PropertyKind.OptionalText))
                add(spec("Appearance", "Border color", item, "borderColor", PropertyKind.OptionalText, "#000000"))
                add(spec("Appearance", "Border width (pt)", item, "borderWidth", PropertyKind.Number, 0.5))
            }
            "richtext" -> {
                add(spec("Data", "Text (markup or RTF; expressions in braces)", item, "text", PropertyKind.Text, "", expression = ExpressionMode.Template))
                add(spec("Appearance", "Font family", item, "fontFamily", PropertyKind.OptionalText))
                add(spec("Appearance", "Font size", item, "fontSize", PropertyKind.OptionalNumber))
                add(spec("Appearance", "Fore color", item, "color", PropertyKind.OptionalText))
                add(spec("Appearance", "Text align", item, "align", PropertyKind.OptionalChoice, options = aligns))
            }
            "toc" -> {
                add(spec("Data", "Title", item, "title", PropertyKind.OptionalText))
                add(int(item, "Max level", "maxLevel", 9, "Data"))
                add(spec("Appearance", "Title font size", item, "titleFontSize", PropertyKind.Number, 14.0))
                add(spec("Appearance", "Font size", item, "fontSize", PropertyKind.Number, 9.0))
                add(spec("Appearance", "Level indent (mm)", item, "levelIndent", PropertyKind.Number, 5.0))
                add(spec("Appearance", "Leader (empty: none)", item, "leader", PropertyKind.OptionalText, "."))
                add(spec("Appearance", "Bold top level", item, "boldTopLevel", PropertyKind.Bool, true))
                add(spec("Appearance", "Font family", item, "fontFamily", PropertyKind.OptionalText))
                add(spec("Appearance", "Color", item, "color", PropertyKind.OptionalText))
            }
            "image" -> {
                add(spec("Data", "Source (expression)", item, "source", PropertyKind.OptionalText, expression = ExpressionMode.Expression))
                add(spec("Data", "Image (base64 / report image name)", item, "data", PropertyKind.OptionalText))
                add(spec("Layout", "Sizing", item, "sizing", PropertyKind.Choice, "Zoom", listOf("Normal", "Stretch", "Zoom", "Squeeze")))
                add(spec("Layout", "Horizontal align", item, "align", PropertyKind.Choice, "Center", aligns))
                add(spec("Layout", "Vertical align", item, "verticalAlign", PropertyKind.Choice, "Middle", verticalAligns))
            }
            "table" -> {
                add(PropertySpec("Columns (mm)", item, "columns", PropertyKind.Text, category = "Layout",
                    read = { item["columns"].mutableArr().orEmpty().mapNotNull { (it as? Number)?.toDouble() }.joinToString("; ") { ReportJson.number(it) } },
                    write = { text -> item["columns"] = ArrayList<Any?>(text.split(';', ' ').mapNotNull { it.trim().replace(',', '.').toDoubleOrNull() }) }))
                add(spec("Appearance", "Font size", item, "fontSize", PropertyKind.Number, 9.0))
                add(spec("Appearance", "Border width (pt)", item, "borderWidth", PropertyKind.Number, 0.5))
                add(spec("Appearance", "Border color", item, "borderColor", PropertyKind.Text, "#000000"))
                add(spec("Appearance", "Padding (mm)", item, "padding", PropertyKind.Number, 1.0))
            }
            "matrix" -> {
                add(dimensions("Rows (fields)", item, "rows"))
                add(dimensions("Columns (fields)", item, "columns"))
                add(PropertySpec("Values", item, "measures", PropertyKind.Text, category = "Data",
                    read = { item["measures"].mutableArr().orEmpty().mapNotNull { it.mutableObj() }.joinToString("; ") { "${it.text("aggregate") ?: "Count"}(${it.text("field") ?: ""})" } },
                    write = { text -> item["measures"] = measures(text) }))
                add(spec("Behavior", "Subtotals", item, "showSubtotals", PropertyKind.Bool, true))
                add(spec("Behavior", "Row grand total", item, "showRowGrandTotal", PropertyKind.Bool, true))
                add(spec("Behavior", "Column grand total", item, "showColumnGrandTotal", PropertyKind.Bool, true))
                add(spec("Layout", "Row header width", item, "rowHeaderWidth", PropertyKind.Number, 35.0))
                add(spec("Layout", "Column width", item, "columnWidth", PropertyKind.Number, 22.0))
                add(spec("Appearance", "Font size", item, "fontSize", PropertyKind.Number, 8.0))
                add(spec("Appearance", "Header background", item, "headerBackground", PropertyKind.OptionalText, "#F2F2F2"))
                add(spec("Appearance", "Grand total background", item, "totalBackground", PropertyKind.OptionalText, "#E7E6E6"))
            }
            "chart" -> {
                add(spec("Data", "Kind", item, "kind", PropertyKind.Choice, "Column", listOf(
                    "Column", "Bar", "Line", "Area", "Pie", "Doughnut", "StackedColumn", "FullStackedColumn", "StackedBar", "FullStackedBar", "StackedArea", "Spline", "Point", "StepLine", "Scatter", "Bubble")))
                add(spec("Data", "Series field (expression)", item, "seriesField", PropertyKind.OptionalText, expression = ExpressionMode.Expression))
                add(spec("Data", "Sort by", item, "sortBy", PropertyKind.Choice, "None", listOf("None", "Argument", "Value")))
                add(spec("Data", "Sort descending", item, "sortDescending", PropertyKind.Bool, false))
                add(spec("Data", "Show others", item, "showOthers", PropertyKind.Bool, false))
                add(spec("Data", "Others label", item, "othersLabel", PropertyKind.OptionalText))
                add(spec("Axes", "Value minimum", item, "valueMin", PropertyKind.OptionalNumber))
                add(spec("Axes", "Value maximum", item, "valueMax", PropertyKind.OptionalNumber))
                add(spec("Axes", "Value axis title", item, "valueAxisTitle", PropertyKind.OptionalText))
                add(spec("Axes", "Category axis title", item, "categoryAxisTitle", PropertyKind.OptionalText))
                add(spec("Axes", "Grid lines", item, "showGridLines", PropertyKind.Bool, true))
                add(spec("Axes", "Logarithmic value axis", item, "valueLogarithmic", PropertyKind.Bool, false))
                add(spec("Axes", "Reverse value axis", item, "valueReversed", PropertyKind.Bool, false))
                add(spec("Axes", "Reverse categories", item, "categoryReversed", PropertyKind.Bool, false))
                add(spec("Axes", "Date axis grouping", item, "categoryDateGroup", PropertyKind.Choice, "None", listOf("None", "Day", "Week", "Month", "Quarter", "Year")))
                add(spec("Appearance", "Pie rotation (degrees)", item, "pieRotation", PropertyKind.Number, 0.0))
                add(spec("Appearance", "Pie clockwise", item, "pieClockwise", PropertyKind.Bool, true))
                add(spec("Layout", "Pane distance (pt)", item, "paneDistance", PropertyKind.Number, 6.0))
                add(spec("Axes", "Automatic scale break", item, "autoScaleBreaks", PropertyKind.Bool, false))
                add(PropertySpec("Scale breaks (from-to; …)", item, "scaleBreaks", PropertyKind.OptionalText, category = "Axes",
                    read = {
                        item["scaleBreaks"].mutableArr().orEmpty().mapNotNull { it.mutableObj() }
                            .joinToString("; ") { "${ReportJson.number(it.num("from"))}-${ReportJson.number(it.num("to"))}" }
                    },
                    write = { text ->
                        // "50-900; 1200-5000" (eksi değer: "-100--50")
                        val breaks = text.split(';').map { it.trim() }.filter { it.isNotEmpty() }.mapNotNull { part ->
                            val match = Regex("""(-?[\d.,]+)\s*-\s*(-?[\d.,]+)""").matchEntire(part) ?: return@mapNotNull null
                            val from = match.groupValues[1].replace(',', '.').toDoubleOrNull()
                            val to = match.groupValues[2].replace(',', '.').toDoubleOrNull()
                            if (from == null || to == null || to <= from) null else linkedMapOf<String, Any?>("from" to from, "to" to to)
                        }
                        if (breaks.isEmpty()) item.remove("scaleBreaks") else item["scaleBreaks"] = ArrayList<Any?>(breaks)
                    }))
                add(PropertySpec("Annotations (category | series: text; …)", item, "annotations", PropertyKind.OptionalText, category = "Appearance",
                    read = {
                        item["annotations"].mutableArr().orEmpty().mapNotNull { it.mutableObj() }.joinToString("; ") { a ->
                            (a.text("category") ?: "") + (a.text("series")?.let { " | $it" } ?: "") + ": " + (a.text("text") ?: "")
                        }
                    },
                    write = { text ->
                        // "Şub 2025 | Satış: Kampanya; Mar 2025: Zirve"
                        val notes = text.split(';').map { it.trim() }.filter { ':' in it }.map { part ->
                            val head = part.substringBefore(':').trim()
                            linkedMapOf<String, Any?>("category" to head.substringBefore('|').trim(), "text" to part.substringAfter(':').trim()).apply {
                                head.substringAfter('|', "").trim().takeIf { it.isNotEmpty() }?.let { put("series", it) }
                            }
                        }
                        if (notes.isEmpty()) item.remove("annotations") else item["annotations"] = ArrayList<Any?>(notes)
                    }))
                add(spec("Axes", "Interlaced (striped background)", item, "interlaced", PropertyKind.Bool, false))
                add(PropertySpec("Constant lines (value color label; …)", item, "constantLines", PropertyKind.OptionalText, category = "Axes",
                    read = {
                        item["constantLines"].mutableArr().orEmpty().mapNotNull { it.mutableObj() }
                            .joinToString("; ") { listOfNotNull(ReportJson.number(it.num("value")), it.text("color"), it.text("label")).joinToString(" ") }
                    },
                    write = { text ->
                        // "100 #E15759 Target; 50"
                        val lines = text.split(';').map { it.trim() }.filter { it.isNotEmpty() }.mapNotNull { part ->
                            val words = part.split(' ').filter { it.isNotEmpty() }
                            val value = words.firstOrNull()?.replace(',', '.')?.toDoubleOrNull() ?: return@mapNotNull null
                            val color = words.getOrNull(1)?.takeIf { it.startsWith("#") }
                            val label = words.drop(if (color != null) 2 else 1).joinToString(" ").ifEmpty { null }
                            linkedMapOf<String, Any?>("value" to value).apply { color?.let { put("color", it) }; label?.let { put("label", it) } }
                        }
                        if (lines.isEmpty()) item.remove("constantLines") else item["constantLines"] = ArrayList<Any?>(lines)
                    }))
                add(spec("Appearance", "Legend position", item, "legendPosition", PropertyKind.Choice, "Bottom", listOf("Bottom", "Top", "Right")))
                add(spec("Appearance", "Legend title", item, "legendTitle", PropertyKind.OptionalText))
                add(spec("Appearance", "Value label position", item, "labelPosition", PropertyKind.Choice, "Outside", listOf("Outside", "Inside", "Center")))
                add(spec("Appearance", "Palette", item, "palette", PropertyKind.Choice, "Default", listOf("Default", "Office", "Pastel", "Bright", "Grayscale")))
                add(spec("Appearance", "Empty text", item, "emptyText", PropertyKind.OptionalText))
                add(spec("Data", "Category (expression)", item, "category", PropertyKind.Text, "", expression = ExpressionMode.Expression))
                add(spec("Data", "Category format", item, "categoryFormat", PropertyKind.OptionalText, format = true))
                add(PropertySpec("Series", item, "series", PropertyKind.Text, category = "Data",
                    read = {
                        item["series"].mutableArr().orEmpty().mapNotNull { it.mutableObj() }
                            .joinToString("; ") { s -> (s.text("value") ?: "Count()") + (s.text("caption")?.let { " as $it" } ?: "") }
                    },
                    write = { text ->
                        // "Sum([amount]) as Tutar; Count()"
                        item["series"] = ArrayList<Any?>(text.split(';').map { it.trim() }.filter { it.isNotEmpty() }.map { part ->
                            val caption = part.substringAfter(" as ", "").trim()
                            linkedMapOf<String, Any?>("value" to part.substringBefore(" as ").trim()).apply { if (caption.isNotEmpty()) put("caption", caption) }
                        })
                    }))
                add(spec("Data", "Max categories", item, "maxCategories", PropertyKind.Number, 30.0))
                add(spec("Appearance", "Title", item, "title", PropertyKind.OptionalText))
                add(spec("Appearance", "Value format", item, "format", PropertyKind.OptionalText, format = true))
                add(spec("Appearance", "Label pattern ({A} {S} {V} {VP})", item, "labelPattern", PropertyKind.OptionalText))
                add(spec("Appearance", "Font size", item, "fontSize", PropertyKind.Number, 7.0))
                add(spec("Behavior", "Show legend", item, "showLegend", PropertyKind.Bool, true))
                add(spec("Behavior", "Show values", item, "showValues", PropertyKind.Bool, false))
            }
            "checkbox" -> {
                add(spec("Data", "Checked (expression)", item, "checked", PropertyKind.Text, "false", expression = ExpressionMode.Expression))
                add(spec("Data", "Text", item, "text", PropertyKind.OptionalText, expression = ExpressionMode.Template))
                add(spec("Appearance", "Glyph align", item, "glyphAlign", PropertyKind.Choice, "Left", listOf("Left", "Right")))
                add(spec("Appearance", "Glyph size (mm)", item, "glyphSize", PropertyKind.Number, 3.5))
                add(spec("Appearance", "Font size", item, "fontSize", PropertyKind.OptionalNumber))
                add(spec("Appearance", "Color", item, "color", PropertyKind.OptionalText))
                add(spec("Appearance", "Style", item, "style", PropertyKind.OptionalChoice, options = styles))
                addAll(editOptions(item, checkBox = true))
            }
            "pageinfo" -> {
                add(spec("Data", "Kind", item, "kind", PropertyKind.Choice, "NumberOfTotal", listOf("PageNumber", "NumberOfTotal", "TotalPages", "DateTime", "RowNumber")))
                add(spec("Data", "Format ({0} page, {1} total)", item, "format", PropertyKind.OptionalText))
                add(PropertySpec("Start page number", item, "startPageNumber", PropertyKind.Number, 1.0, category = "Data",
                    read = { ((item["startPageNumber"] as? Number)?.toInt() ?: 1).toString() },
                    write = { text -> text.toIntOrNull()?.let { if (it == 1) item.remove("startPageNumber") else item["startPageNumber"] = it } }))
                add(PropertySpec("Running group (level, 1 = outer)", item, "runningGroup", PropertyKind.OptionalNumber, category = "Data",
                    read = { (item["runningGroup"] as? Number)?.toInt()?.toString() ?: "" },
                    write = { text -> val n = text.toIntOrNull(); if (n == null) item.remove("runningGroup") else item["runningGroup"] = n }))
                add(spec("Appearance", "Font size", item, "fontSize", PropertyKind.OptionalNumber))
                add(spec("Appearance", "Bold", item, "bold", PropertyKind.Bool, false))
                add(spec("Appearance", "Text align", item, "align", PropertyKind.OptionalChoice, options = aligns))
                add(spec("Appearance", "Color", item, "color", PropertyKind.OptionalText))
                add(spec("Appearance", "Style", item, "style", PropertyKind.OptionalChoice, options = styles))
            }
            "pagebreak" -> {}
            "barcode" -> {
                add(spec("Data", "Symbology", item, "symbology", PropertyKind.Choice, "Code128", listOf("Code128", "Code39", "Ean13", "QRCode")))
                add(spec("Data", "Text", item, "text", PropertyKind.Text, "", expression = ExpressionMode.Template))
                add(spec("Data", "QR error correction", item, "errorCorrection", PropertyKind.Choice, "M", listOf("L", "M", "Q", "H")))
                add(spec("Appearance", "Show text", item, "showText", PropertyKind.Bool, true))
                add(spec("Appearance", "Module (mm, empty: fit)", item, "module", PropertyKind.OptionalNumber))
                add(spec("Appearance", "Align", item, "align", PropertyKind.Choice, "Center", aligns))
                add(spec("Appearance", "Color", item, "color", PropertyKind.OptionalText))
                add(spec("Appearance", "Background", item, "background", PropertyKind.OptionalText))
                add(spec("Appearance", "Font size", item, "fontSize", PropertyKind.OptionalNumber))
            }
            "panel" -> {
                add(spec("Appearance", "Background", item, "background", PropertyKind.OptionalText))
                add(spec("Appearance", "Border color", item, "borderColor", PropertyKind.OptionalText))
                add(spec("Appearance", "Border width (pt)", item, "borderWidth", PropertyKind.Number, 0.0))
                add(spec("Behavior", "Can grow", item, "canGrow", PropertyKind.Bool, true))
                add(binding(item, "Background"))
            }
            "sparkline" -> {
                add(spec("Data", "Value (expression)", item, "value", PropertyKind.Text, "", expression = ExpressionMode.Expression))
                add(spec("Appearance", "View", item, "view", PropertyKind.Choice, "Line", listOf("Line", "Area", "Bar", "WinLoss")))
                add(spec("Appearance", "Color", item, "color", PropertyKind.OptionalText))
                add(spec("Appearance", "Negative color", item, "negativeColor", PropertyKind.OptionalText))
                add(spec("Appearance", "Line width (pt)", item, "lineWidth", PropertyKind.Number, 1.0))
                add(spec("Behavior", "Highlight max", item, "highlightMax", PropertyKind.Bool, false))
                add(spec("Behavior", "Highlight min", item, "highlightMin", PropertyKind.Bool, false))
                add(spec("Behavior", "Highlight start", item, "highlightStart", PropertyKind.Bool, false))
                add(spec("Behavior", "Highlight end", item, "highlightEnd", PropertyKind.Bool, true))
                add(spec("Behavior", "Highlight negative", item, "highlightNegative", PropertyKind.Bool, true))
            }
            "gauge" -> {
                add(spec("Data", "Value (expression)", item, "value", PropertyKind.Text, "0", expression = ExpressionMode.Expression))
                add(spec("Data", "Target (expression)", item, "target", PropertyKind.OptionalText, expression = ExpressionMode.Expression))
                add(spec("Data", "Minimum", item, "minimum", PropertyKind.Number, 0.0))
                add(spec("Data", "Maximum", item, "maximum", PropertyKind.Number, 100.0))
                add(PropertySpec("Ranges (from-to color; …)", item, "ranges", PropertyKind.Text, category = "Data",
                    read = {
                        item["ranges"].mutableArr().orEmpty().mapNotNull { it.mutableObj() }
                            .joinToString("; ") { "${ReportJson.number(it.num("from"))}-${ReportJson.number(it.num("to"))} ${it.text("color") ?: ""}".trim() }
                    },
                    write = { text ->
                        // "0-50 #E15759; 50-80 #F28E2B"
                        val ranges = text.split(';').map { it.trim() }.filter { it.isNotEmpty() }.mapNotNull { part ->
                            val bounds = part.substringBefore(' ').split('-')
                            val from = bounds.getOrNull(0)?.replace(',', '.')?.toDoubleOrNull()
                            val to = bounds.getOrNull(1)?.replace(',', '.')?.toDoubleOrNull()
                            if (from == null || to == null) null else linkedMapOf<String, Any?>("from" to from, "to" to to, "color" to part.substringAfter(' ', "").trim())
                        }
                        if (ranges.isEmpty()) item.remove("ranges") else item["ranges"] = ArrayList<Any?>(ranges)
                    }))
                add(spec("Appearance", "Kind", item, "kind", PropertyKind.Choice, "Circular", listOf("Circular", "Linear")))
                add(spec("Appearance", "Color", item, "color", PropertyKind.OptionalText))
                add(spec("Appearance", "Text color", item, "textColor", PropertyKind.OptionalText))
                add(spec("Appearance", "Show value", item, "showValue", PropertyKind.Bool, true))
                add(spec("Appearance", "Value format", item, "format", PropertyKind.OptionalText, format = true))
                add(spec("Appearance", "Font size", item, "fontSize", PropertyKind.OptionalNumber))
            }
            "pdf" -> {
                add(spec("Data", "Source (expression: byte[] field)", item, "source", PropertyKind.OptionalText, expression = ExpressionMode.Expression))
                add(spec("Data", "PDF (base64 / report image name)", item, "data", PropertyKind.OptionalText))
                add(spec("Data", "Pages (1,3-5; empty: all)", item, "pageRange", PropertyKind.OptionalText))
                add(spec("Behavior", "Each page on its own report page", item, "generateOwnPages", PropertyKind.Bool, true))
            }
            "subreport" -> {
                add(spec("Data", "Report name", item, "reportName", PropertyKind.OptionalText))
                add(PropertySpec("Parameters", item, "parameters", PropertyKind.Text, category = "Data",
                    read = { item["parameters"].mutableObj().orEmpty().entries.joinToString("; ") { "${it.key}=${it.value}" } },
                    write = { text ->
                        item["parameters"] = LinkedHashMap<String, Any?>().apply {
                            text.split(';').map { it.trim() }.filter { '=' in it }.forEach { put(it.substringBefore('=').trim(), it.substringAfter('=').trim()) }
                        }
                    }))
            }
            else -> {
                add(spec("Data", "Text", item, "text", PropertyKind.Text, "", expression = ExpressionMode.Template))
                add(spec("Data", "Format", item, "format", PropertyKind.OptionalText, format = true))
                add(spec("Appearance", "Font family", item, "fontFamily", PropertyKind.OptionalText))
                add(spec("Appearance", "Font size", item, "fontSize", PropertyKind.OptionalNumber))
                add(spec("Appearance", "Bold", item, "bold", PropertyKind.Bool, false))
                add(spec("Appearance", "Italic", item, "italic", PropertyKind.Bool, false))
                add(spec("Appearance", "Text align", item, "align", PropertyKind.OptionalChoice, options = aligns))
                add(spec("Appearance", "Vertical align", item, "verticalAlign", PropertyKind.OptionalChoice, options = verticalAligns))
                add(spec("Appearance", "Fore color", item, "color", PropertyKind.OptionalText))
                add(spec("Appearance", "Back color", item, "background", PropertyKind.OptionalText))
                add(spec("Appearance", "Border width (pt)", item, "borderWidth", PropertyKind.OptionalNumber))
                add(spec("Appearance", "Border color", item, "borderColor", PropertyKind.OptionalText))
                add(spec("Appearance", "Borders", item, "borderSides", PropertyKind.OptionalText))
                add(spec("Appearance", "Border style", item, "borderDash", PropertyKind.Choice, "Solid", DASHES))
                add(spec("Appearance", "Underline", item, "underline", PropertyKind.Bool, false))
                add(spec("Data", "Excel cell format (e.g. #,##0.00, dd.mm.yyyy)", item, "xlsxFormat", PropertyKind.OptionalText))
                add(spec("Appearance", "Strikeout", item, "strikeout", PropertyKind.Bool, false))
                add(spec("Appearance", "Style", item, "style", PropertyKind.OptionalChoice, options = styles))
                add(spec("Behavior", "Can grow", item, "canGrow", PropertyKind.Bool, true))
                add(spec("Behavior", "Can shrink", item, "canShrink", PropertyKind.Bool, false))
                add(spec("Behavior", "Word wrap", item, "wordWrap", PropertyKind.Bool, true))
                add(spec("Data", "Null value text", item, "nullValueText", PropertyKind.OptionalText))
                add(spec("Behavior", "Interactive sorting (expression)", item, "sortField", PropertyKind.OptionalText, expression = ExpressionMode.Expression))
                add(PropertySpec("Angle (degrees)", item, "angle", PropertyKind.Choice, options = listOf("0", "90", "180", "270", "45", "-45"), category = "Appearance",
                    read = { ((item["angle"] as? Number)?.toInt() ?: 0).toString() },
                    write = { text -> text.toIntOrNull()?.let { if (it == 0) item.remove("angle") else item["angle"] = it } }))
                add(spec("Behavior", "Text trimming", item, "trimming", PropertyKind.Choice, "None", listOf("None", "Ellipsis")))
                add(spec("Behavior", "Process duplicates", item, "processDuplicates", PropertyKind.Choice, "Leave", listOf("Leave", "Merge", "Suppress", "SuppressAndShrink")))
                for (key in listOf("Color", "Background", "Bold", "Italic", "FontSize", "Align", "BorderColor", "Style")) add(binding(item, key))
                if (item.text("type").let { it == null || it == "text" }) addAll(editOptions(item, checkBox = false))
            }
        }
    }

    /** Tam sayı özelliği (varsayılan yazılmaz). */
    private fun int(item: MutableMap<String, Any?>, label: String, key: String, default: Int, category: String) =
        PropertySpec(label, item, key, PropertyKind.Number, default.toDouble(), category = category,
            read = { ((item[key] as? Number)?.toInt() ?: default).toString() },
            write = { text -> text.toIntOrNull()?.let { if (it == default) item.remove(key) else item[key] = it } })

    private val DASHES = listOf("Solid", "Dash", "Dot", "DashDot")

    /** Renk özelliği mi (renk seçicisi gösterilir). */
    internal fun isColor(key: String): Boolean = key.contains("color", ignoreCase = true) || key in setOf("background", "fill", "stroke")

    /** Matrix grupları "kategori; yıl" diye yazılır; var olan grubun diğer ayarları (tarih aralığı, Top N) korunur. */
    private fun dimensions(label: String, item: MutableMap<String, Any?>, key: String) = PropertySpec(label, item, key, PropertyKind.Text, category = "Data",
        read = { item[key].mutableArr().orEmpty().mapNotNull { it.mutableObj()?.text("field") }.joinToString("; ") },
        write = { text ->
            val existing = item[key].mutableArr().orEmpty().mapNotNull { it.mutableObj() }.associateBy { it.text("field") }
            item[key] = ArrayList<Any?>(text.split(';').map { it.trim() }.filter { it.isNotEmpty() }.map { existing[it] ?: linkedMapOf<String, Any?>("field" to it) })
        })

    /** "Sum(amount); Count()" → değer listesi. Bilinmeyen özet adı Sum sayılır. */
    private fun measures(text: String): ArrayList<Any?> = ArrayList<Any?>(text.split(';').map { it.trim() }.filter { it.isNotEmpty() }.map { part ->
        val name = part.substringBefore('(').trim()
        val field = part.substringAfter('(', "").substringBefore(')').trim().removePrefix("[").removeSuffix("]")
        val aggregate = aggregates.firstOrNull { it.equals(name, ignoreCase = true) } ?: "Sum"
        linkedMapOf<String, Any?>("field" to field.ifEmpty { null }, "aggregate" to aggregate)
    })
}
