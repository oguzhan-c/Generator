// ReportWizard.kt: rapor sihirbazı (DevExpress'teki Report Wizard): tür, veri, gruplar, özetler, düzen ve stil adımları; sağda canlı önizleme.
package com.canfx.canfxgen.report

import com.canfx.canfxgen.ReportSourceState
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.ui.CheckBoxList
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextField
import com.intellij.ui.table.JBTable
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.CardLayout
import java.awt.Color
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.GridLayout
import java.awt.RenderingHints
import java.awt.event.ActionEvent
import javax.swing.Action
import javax.swing.BorderFactory
import javax.swing.BoxLayout
import javax.swing.ButtonGroup
import javax.swing.DefaultListModel
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.JRadioButton
import javax.swing.ListSelectionModel
import javax.swing.table.DefaultTableModel

/** Raporun türü (sihirbazın 1. adımı). */
internal enum class WizardKind(val label: String, val hint: String) {
    Table("Table report", "One row per record under column headers. Optional grand totals."),
    Grouped("Grouped report", "Rows grouped by one or more fields, with a header per group and group totals."),
    Summary("Summary report", "Only the groups and their totals: one line per group, without the detail rows."),
    CrossTab("Cross-tab report", "Pivot table: rows and columns as dimensions, values as measures."),
    Chart("Chart report", "Visual chart: bar, line, pie or other chart types with category and value axes."),
    Label("Label report", "Mailing labels: multi-column layout with address or product labels (e.g. 70×36 mm)."),
}

/** Renk takımı: başlık satırı, vurgu, grup şeridi ve çift satır renkleri. */
internal class WizardTheme(val name: String, val header: String, val headerText: String, val accent: String, val tint: String, val zebra: String) {
    override fun toString() = name
}

internal val wizardThemes = listOf(
    WizardTheme("Classic", "#E5E7EB", "#111827", "#111827", "#F3F4F6", "#F9FAFB"),
    WizardTheme("Blue", "#1D4ED8", "#FFFFFF", "#1D4ED8", "#DBEAFE", "#EFF6FF"),
    WizardTheme("Green", "#047857", "#FFFFFF", "#047857", "#D1FAE5", "#ECFDF5"),
    WizardTheme("Orange", "#C2410C", "#FFFFFF", "#C2410C", "#FFEDD5", "#FFF7ED"),
    WizardTheme("Slate", "#334155", "#FFFFFF", "#334155", "#E2E8F0", "#F8FAFC"),
    WizardTheme("Red", "#DC2626", "#FFFFFF", "#DC2626", "#FEE2E2", "#FEF2F2"),
    WizardTheme("Purple", "#7C3AED", "#FFFFFF", "#7C3AED", "#EDE9FE", "#F5F3FF"),
    WizardTheme("Dark", "#1F2937", "#F9FAFB", "#6B7280", "#374151", "#1F2937"),
)

/** Sihirbazın seçimleri. */
internal data class WizardChoices(
    val source: String,
    val title: String,
    /** Detay sütunları (gruplananlar hariç, sihirbazdaki sırayla). */
    val fields: List<FieldInfo>,
    val groups: List<FieldInfo>,
    /** Özetler: alan → fonksiyonlar (Sum, Avg, Min, Max, Count). */
    val summaries: Map<String, List<String>>,
    val landscape: Boolean,
    val pageNumbers: Boolean,
    val zebra: Boolean,
    val kind: WizardKind = WizardKind.Table,
    val theme: WizardTheme = wizardThemes[0],
    /** Rapora giren bütün alanlar (gruplar dahil), sihirbazdaki sırayla. */
    val included: List<FieldInfo> = fields + groups,
)

/** Entity'den rapor kaynağı (Rider: entity → Report for ...): sihirbazın veri adımına kaynak adı ve görünen ad da girer. */
internal class EntityMode(val state: ReportSourceState)

/**
 * Report Wizard (DevExpress'teki gibi adım adım): 1 tür, 2 veri ve sütunlar, 3 gruplama, 4 özetler, 5 düzen ve stil,
 * 6 başlık. Sağda raporun canlı küçük önizlemesi. Bitince [choices] dolar; rapor [ReportWizardBuilder] ile kurulur.
 * [entity] verilirse (entity → rapor) kaynak adı ve rapor dosyasının adı da sorulur; verilmezse kaynak [sources]'tan seçilir.
 */
internal class ReportWizardDialog(
    project: Project,
    private val sources: List<SourceInfo>,
    current: String?,
    private val entity: ReportSourceState? = null,
) : DialogWrapper(project) {
    private val stepNames = listOf("Report type", "Data and columns", "Grouping", "Summaries", "Layout and style", "Finish")
    private val groupingStep = 2
    private val summariesStep = 3
    private val lastStep = stepNames.lastIndex

    private var step = 0
    private var kind = WizardKind.Table

    // 2. adım
    private val source = ComboBox(sources.map { it.name }.toTypedArray()).apply {
        current?.let { selectedItem = sources.firstOrNull { s -> s.name.equals(it, ignoreCase = true) }?.name ?: selectedItem }
    }
    private val sourceNameField = JBTextField(entity?.name ?: "")
    private val sourceCaptionField = JBTextField(entity?.caption ?: "")
    private val fieldModel = object : DefaultTableModel(arrayOf("Include", "Field", "Type", "Caption"), 0) {
        override fun getColumnClass(column: Int): Class<*> = if (column == 0) Boolean::class.javaObjectType else String::class.java
        override fun isCellEditable(row: Int, column: Int): Boolean = column == 0 || column == 3
    }
    private val fieldTable = JBTable(fieldModel).apply {
        columnModel.getColumn(0).maxWidth = JBUI.scale(70)
        putClientProperty("terminateEditOnFocusLost", true)
    }
    private var infoByName: Map<String, FieldInfo> = emptyMap()
    private var painting = false

    // 3. adım
    private val availableModel = DefaultListModel<FieldInfo>()
    private val groupModel = DefaultListModel<FieldInfo>()

    // 4. adım
    private val summaries = CheckBoxList<Pair<String, String>>()

    // 5. adım
    private val landscape = JBCheckBox("Landscape orientation")
    private val pageNumbers = JBCheckBox("Page numbers in the page footer", true)
    private val zebra = JBCheckBox("Shade every other row", true)
    private val themeList = JBList(wizardThemes).apply { selectionMode = ListSelectionModel.SINGLE_SELECTION; selectedIndex = 1 }

    // 6. adım
    private val titleField = JBTextField()
    private val reportNameField = JBTextField(entity?.defaultReport ?: "")
    private val finishSummary = JBLabel()

    private val refreshers = HashMap<Int, () -> Unit>()
    private val stepLabels = stepNames.map { JBLabel(it) }
    private val cards = CardLayout()
    private val cardPanel = JPanel(cards)
    private val preview = Preview()

    private val backAction = object : DialogWrapperAction("< Back") {
        override fun doAction(e: ActionEvent?) = move(-1)
    }
    private val nextAction = object : DialogWrapperAction("Next >") {
        override fun doAction(e: ActionEvent?) = move(1)
    }

    var choices: WizardChoices? = null
        private set

    /** Entity modunda: kaynak adı, görünen ad ve rapor dosyasının adı (doOK sonrası). */
    val sourceName: String get() = sourceNameField.text.trim()
    val sourceCaption: String get() = sourceCaptionField.text.trim()
    val reportName: String get() = reportNameField.text.trim()

    /** Rapordaki alan adından entity'deki özellik adı (entity modu). */
    fun propertyOf(field: String): String = entity?.fields?.firstOrNull { it.field == field }?.property ?: field

    init {
        title = if (entity == null) "Report Wizard" else "Report Wizard: ${entity.entity}"
        setOKButtonText("Finish")
        source.addActionListener { fillFields() }
        fillFields()
        fieldModel.addTableModelListener { preview.repaint() }
        listOf<JBCheckBox>(landscape, pageNumbers, zebra).forEach { it.addActionListener { preview.repaint() } }
        themeList.addListSelectionListener { preview.repaint() }
        titleField.document.addDocumentListener(object : javax.swing.event.DocumentListener {
            override fun insertUpdate(e: javax.swing.event.DocumentEvent?) = preview.repaint()
            override fun removeUpdate(e: javax.swing.event.DocumentEvent?) = preview.repaint()
            override fun changedUpdate(e: javax.swing.event.DocumentEvent?) = preview.repaint()
        })
        init()
        goTo(0)
    }

    private fun selected(): SourceInfo? =
        if (entity != null) sources.firstOrNull() else sources.firstOrNull { it.name == source.selectedItem }

    private fun fillFields() {
        val info = selected()
        fieldModel.rowCount = 0
        groupModel.clear()
        infoByName = info?.fields.orEmpty().associateBy { it.name }
        info?.fields.orEmpty().forEach { field ->
            val included = entity?.fields?.firstOrNull { it.field == field.name }?.included ?: true
            fieldModel.addRow(arrayOf<Any>(included, field.name, field.type, field.caption ?: ""))
        }
        titleField.text = info?.caption ?: info?.name ?: ""
        fillSummaries()
    }

    // ---------------------------------------------------------------- seçimler

    /** Tablodaki alanlar sırayla; başlık sütunundaki düzenleme alana işlenir. */
    private fun rows(): List<Pair<Boolean, FieldInfo>> {
        // Çizim sırasında düzenleme kapatılmaz (yazılmakta olan başlık yarıda kesilmesin).
        if (!painting && fieldTable.isEditing) fieldTable.cellEditor?.stopCellEditing()
        return (0 until fieldModel.rowCount).mapNotNull { row ->
            val name = fieldModel.getValueAt(row, 1) as? String ?: return@mapNotNull null
            val info = infoByName[name] ?: return@mapNotNull null
            val caption = (fieldModel.getValueAt(row, 3) as? String)?.trim().orEmpty()
            (fieldModel.getValueAt(row, 0) == true) to info.copy(caption = caption.ifEmpty { null })
        }
    }

    private fun includedFields(): List<FieldInfo> = rows().filter { it.first }.map { it.second }

    private fun groupFields(): List<FieldInfo> {
        val byName = includedFields().associateBy { it.name }
        return (0 until groupModel.size()).mapNotNull { byName[groupModel.get(it).name] }
    }

    private fun selectedSummaries(): Map<String, List<String>> =
        (0 until summaries.itemsCount).mapNotNull { i -> summaries.getItemAt(i)?.takeIf { summaries.isItemSelected(i) } }
            .groupBy({ it.first }, { it.second })

    private fun label(field: FieldInfo) = field.caption?.takeIf { it.isNotBlank() }?.let { "$it (${field.name})" } ?: field.name

    /** Şu anki seçimler (önizleme ve sonuç için). */
    private fun snapshot(): WizardChoices {
        val included = includedFields()
        val grouped = if (kind == WizardKind.Table) emptyList() else groupFields()
        val sums = selectedSummaries().filterKeys { name -> included.any { it.name == name } }
        return WizardChoices(
            selected()?.name ?: "",
            titleField.text.trim(),
            included.filter { f -> grouped.none { it.name == f.name } },
            grouped,
            sums,
            landscape.isSelected,
            pageNumbers.isSelected,
            zebra.isSelected,
            kind,
            themeList.selectedValue ?: wizardThemes[0],
            included,
        )
    }

    // ---------------------------------------------------------------- adımlar

    private fun typePanel(): JComponent {
        val group = ButtonGroup()
        val box = JPanel().apply { layout = BoxLayout(this, BoxLayout.Y_AXIS) }
        box.add(JBLabel("What kind of report do you want to create?").apply { font = font.deriveFont(Font.BOLD) })
        box.add(javax.swing.Box.createVerticalStrut(JBUI.scale(10)))
        for (k in WizardKind.entries) {
            val radio = JRadioButton(k.label, k == kind).apply {
                font = font.deriveFont(Font.BOLD)
                addActionListener { kind = k; preview.repaint() }
            }
            group.add(radio)
            box.add(radio)
            box.add(JBLabel(k.hint).apply { foreground = JBColor.GRAY; border = BorderFactory.createEmptyBorder(0, JBUI.scale(24), JBUI.scale(12), 0) })
        }
        return JPanel(BorderLayout()).apply { add(box, BorderLayout.NORTH) }
    }

    private fun dataPanel(): JComponent {
        val top = JPanel(GridLayout(0, 2, JBUI.scale(8), JBUI.scale(4)))
        if (entity == null) {
            top.add(JBLabel("Data source:")); top.add(source)
        } else {
            top.add(JBLabel("Source name (dataSource in reports):")); top.add(sourceNameField)
            top.add(JBLabel("Caption:")); top.add(sourceCaptionField)
        }
        val buttons = JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(4), 0)).apply {
            add(JButton("Move up").apply { addActionListener { moveRow(-1) } })
            add(JButton("Move down").apply { addActionListener { moveRow(1) } })
            add(JButton("Select all").apply { addActionListener { setAll(true) } })
            add(JButton("Select none").apply { addActionListener { setAll(false) } })
        }
        return JPanel(BorderLayout(0, JBUI.scale(6))).apply {
            add(top, BorderLayout.NORTH)
            add(JBScrollPane(fieldTable), BorderLayout.CENTER)
            add(JPanel(BorderLayout()).apply {
                add(buttons, BorderLayout.NORTH)
                add(JBLabel("Checked fields become columns, in this order. Captions are the column headers; empty = the field name.").apply { foreground = JBColor.GRAY }, BorderLayout.SOUTH)
            }, BorderLayout.SOUTH)
        }
    }

    private fun moveRow(delta: Int) {
        if (fieldTable.isEditing) fieldTable.cellEditor?.stopCellEditing()
        val row = fieldTable.selectedRow
        val target = row + delta
        if (row < 0 || target < 0 || target >= fieldModel.rowCount) return
        fieldModel.moveRow(row, row, target)
        fieldTable.setRowSelectionInterval(target, target)
    }

    private fun setAll(value: Boolean) {
        for (row in 0 until fieldModel.rowCount) fieldModel.setValueAt(value, row, 0)
    }

    private fun groupingPanel(): JComponent {
        val available = JBList(availableModel)
        val groups = JBList(groupModel)
        fun refreshAvailable() {
            val included = includedFields()
            for (i in groupModel.size() - 1 downTo 0) if (included.none { it.name == groupModel.get(i).name }) groupModel.remove(i)
            availableModel.clear()
            included.filter { f -> (0 until groupModel.size()).none { groupModel.get(it).name == f.name } }.forEach(availableModel::addElement)
        }
        refreshers[groupingStep] = ::refreshAvailable
        fun add() {
            available.selectedValuesList.forEach { groupModel.addElement(it) }
            refreshAvailable()
            preview.repaint()
        }
        fun remove() {
            groups.selectedValuesList.forEach { groupModel.removeElement(it) }
            refreshAvailable()
            preview.repaint()
        }
        fun shift(delta: Int) {
            val i = groups.selectedIndex
            val j = i + delta
            if (i < 0 || j < 0 || j >= groupModel.size()) return
            val item = groupModel.remove(i)
            groupModel.add(j, item)
            groups.selectedIndex = j
            preview.repaint()
        }
        val middle = JPanel(GridLayout(0, 1, 0, JBUI.scale(4))).apply {
            add(JButton("Add >").apply { addActionListener { add() } })
            add(JButton("< Remove").apply { addActionListener { remove() } })
            add(JButton("Up").apply { addActionListener { shift(-1) } })
            add(JButton("Down").apply { addActionListener { shift(1) } })
        }
        // Eşit genişlik: iki liste, ortada düğmeler.
        val panel = JPanel(java.awt.GridBagLayout())
        val c = java.awt.GridBagConstraints().apply { fill = java.awt.GridBagConstraints.BOTH; weighty = 1.0; insets = JBUI.insets(0, 0, 0, 8) }
        c.gridx = 0; c.weightx = 1.0; panel.add(JPanel(BorderLayout()).apply { add(JBLabel("Available fields"), BorderLayout.NORTH); add(JBScrollPane(available), BorderLayout.CENTER) }, c)
        c.gridx = 1; c.weightx = 0.0; c.fill = java.awt.GridBagConstraints.VERTICAL; panel.add(JPanel(BorderLayout()).apply { add(middle, BorderLayout.NORTH) }, c)
        c.gridx = 2; c.weightx = 1.0; c.fill = java.awt.GridBagConstraints.BOTH; c.insets = JBUI.insets(0); panel.add(JPanel(BorderLayout()).apply { add(JBLabel("Group by (outermost first)"), BorderLayout.NORTH); add(JBScrollPane(groups), BorderLayout.CENTER) }, c)
        return JPanel(BorderLayout(0, JBUI.scale(6))).apply {
            add(JBLabel("Group the rows by one or more fields. Each group gets a header line, and a footer with totals when summaries are chosen.").apply { foreground = JBColor.GRAY }, BorderLayout.NORTH)
            add(panel, BorderLayout.CENTER)
        }
    }

    private fun summariesPanel(): JComponent = JPanel(BorderLayout(0, JBUI.scale(6))).apply {
        add(JBLabel("Totals for number fields. They appear in the group footers and in the report footer.").apply { foreground = JBColor.GRAY }, BorderLayout.NORTH)
        add(JBScrollPane(summaries), BorderLayout.CENTER)
    }

    private fun fillSummaries() {
        val before = selectedSummaries()
        summaries.clear()
        val included = includedFields()
        included.filter { it.type == "Number" }.forEach { field ->
            for (kind in listOf("Sum", "Avg", "Min", "Max"))
                summaries.addItem(field.name to kind, "$kind of ${label(field)}", before[field.name]?.contains(kind) ?: (kind == "Sum"))
        }
        included.firstOrNull()?.let { summaries.addItem(it.name to "Count", "Count of rows", before[it.name]?.contains("Count") ?: false) }
        summaries.repaint()
    }

    private fun stylePanel(): JComponent {
        val options = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            add(JBLabel("Page").apply { font = font.deriveFont(Font.BOLD) })
            add(landscape)
            add(pageNumbers)
            add(zebra)
        }
        return JPanel(BorderLayout(0, JBUI.scale(10))).apply {
            add(options, BorderLayout.NORTH)
            add(JPanel(BorderLayout()).apply {
                add(JBLabel("Color scheme").apply { font = font.deriveFont(Font.BOLD) }, BorderLayout.NORTH)
                add(JBScrollPane(themeList), BorderLayout.CENTER)
            }, BorderLayout.CENTER)
        }
    }

    private fun finishPanel(): JComponent {
        val form = JPanel(GridLayout(0, 1, 0, JBUI.scale(4)))
        form.add(JBLabel("Report title").apply { font = font.deriveFont(Font.BOLD) })
        form.add(titleField)
        if (entity != null) {
            form.add(JBLabel("Report file (Reports/<name>.cfxreport)").apply { font = font.deriveFont(Font.BOLD) })
            form.add(reportNameField)
        }
        return JPanel(BorderLayout(0, JBUI.scale(12))).apply {
            add(form, BorderLayout.NORTH)
            add(finishSummary, BorderLayout.CENTER)
        }
    }

    override fun createCenterPanel(): JComponent {
        val panels = listOf(typePanel(), dataPanel(), groupingPanel(), summariesPanel(), stylePanel(), finishPanel())
        panels.forEachIndexed { i, p -> cardPanel.add(p, "step$i") }
        val steps = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            border = BorderFactory.createEmptyBorder(0, 0, 0, JBUI.scale(12))
            add(JBLabel("Report Wizard").apply { font = font.deriveFont(Font.BOLD, font.size2D + 2f); border = BorderFactory.createEmptyBorder(0, 0, JBUI.scale(10), 0) })
            stepLabels.forEachIndexed { i, label -> label.text = "${i + 1}. ${stepNames[i]}"; label.border = BorderFactory.createEmptyBorder(JBUI.scale(3), 0, JBUI.scale(3), 0); add(label) }
        }
        return JPanel(BorderLayout(JBUI.scale(8), 0)).apply {
            add(JPanel(BorderLayout()).apply { add(steps, BorderLayout.NORTH) }, BorderLayout.WEST)
            add(cardPanel, BorderLayout.CENTER)
            add(preview, BorderLayout.EAST)
            preferredSize = Dimension(JBUI.scale(940), JBUI.scale(500))
        }
    }

    override fun createActions(): Array<Action> = arrayOf(backAction, nextAction, okAction, cancelAction)

    /** Atlanacak adımlar: tablo raporunda gruplama yok. */
    private fun skipped(index: Int): Boolean = index == groupingStep && kind == WizardKind.Table

    private fun move(delta: Int) {
        if (delta > 0) validate(step)?.let { setErrorText(it); return }
        setErrorText(null)
        var next = step + delta
        while (next in 0..lastStep && skipped(next)) next += delta
        if (next in 0..lastStep) goTo(next)
    }

    private fun goTo(index: Int) {
        step = index
        if (index == summariesStep) fillSummaries()
        refreshers[index]?.invoke()
        if (index == lastStep) finishSummary.text = describe()
        cards.show(cardPanel, "step$index")
        stepLabels.forEachIndexed { i, l ->
            l.font = l.font.deriveFont(if (i == index) Font.BOLD else Font.PLAIN)
            l.foreground = if (i == index) JBColor.foreground() else JBColor.GRAY
            l.isVisible = !skipped(i)
        }
        backAction.isEnabled = index > 0
        nextAction.isEnabled = index < lastStep
        okAction.isEnabled = index == lastStep
        preview.repaint()
    }

    private fun describe(): String {
        val c = snapshot()
        val lines = mutableListOf("<b>${c.kind.label}</b> from <b>${if (entity != null) sourceName else c.source}</b>")
        lines += "${c.included.size} columns" + if (c.groups.isNotEmpty()) ", grouped by ${c.groups.joinToString(" › ") { it.caption ?: it.name }}" else ""
        if (c.summaries.isNotEmpty()) lines += "Totals: " + c.summaries.entries.joinToString("; ") { "${it.key} (${it.value.joinToString(", ")})" }
        lines += (if (c.landscape) "Landscape" else "Portrait") + ", ${c.theme.name} colors"
        return "<html>${lines.joinToString("<br/>")}<br/><br/><span style='color:gray'>Finish creates the report; you can change anything in the designer afterwards.</span></html>"
    }

    // ---------------------------------------------------------------- doğrulama

    private fun validate(at: Int): String? = when (at) {
        1 -> when {
            entity != null && !sourceName.matches(Regex("[A-Za-z][A-Za-z0-9_-]*")) -> "Source name: letters, digits, '-' and '_', starting with a letter."
            includedFields().isEmpty() -> "Choose at least one field."
            rows().any { it.second.caption?.let { c -> c.contains(';') || c.contains('=') } == true } -> "Captions cannot contain ';' or '='."
            else -> null
        }
        groupingStep -> if (kind != WizardKind.Table && groupFields().isEmpty()) "Add at least one field to group by (or go back and choose Table report)." else null
        summariesStep -> if (kind == WizardKind.Summary && selectedSummaries().isEmpty()) "A summary report needs at least one total." else null
        lastStep -> if (entity != null && !reportName.matches(Regex("[A-Za-z0-9][A-Za-z0-9_.-]*"))) "Report file name: letters, digits, '.', '-' and '_'." else null
        else -> null
    }

    override fun doOKAction() {
        for (i in 1..lastStep) validate(i)?.let { setErrorText(it); return }
        choices = snapshot()
        super.doOKAction()
    }

    // ---------------------------------------------------------------- canlı önizleme

    /** Sayfanın küçük şeması: başlık, sütun başlıkları, gruplar, örnek satırlar, toplamlar ve sayfa altlığı. */
    private inner class Preview : JComponent() {
        init {
            preferredSize = Dimension(JBUI.scale(250), JBUI.scale(400))
        }

        private fun color(hex: String): Color = Color.decode(hex)

        override fun paintComponent(g: Graphics) {
            painting = true
            val c = try { snapshot() } finally { painting = false }
            val g2 = g.create() as Graphics2D
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
                val ratio = if (c.landscape) 297.0 / 210.0 else 210.0 / 297.0
                val maxW = width - 12
                val maxH = height - 12
                var pageW = maxW
                var pageH = (pageW / ratio).toInt()
                if (pageH > maxH) { pageH = maxH; pageW = (pageH * ratio).toInt() }
                val x0 = (width - pageW) / 2
                val y0 = 6
                g2.color = JBColor.border()
                g2.fillRect(x0 + 2, y0 + 2, pageW, pageH)
                g2.color = Color.WHITE
                g2.fillRect(x0, y0, pageW, pageH)
                g2.color = Color.LIGHT_GRAY
                g2.drawRect(x0, y0, pageW, pageH)

                val pad = pageW / 14
                val left = x0 + pad
                val inner = pageW - 2 * pad
                var y = y0 + pad
                val fontPx = maxOf(6f, pageW / 24f)
                val small = g2.font.deriveFont(fontPx)
                val bold = small.deriveFont(Font.BOLD)
                val rowH = (fontPx * 1.7f).toInt()
                val theme = c.theme
                val columns = c.included.ifEmpty { listOf(FieldInfo("", "String", null)) }
                val weights = columns.map { ReportWizardBuilder.weight(it) }
                val total = weights.sum()
                val xs = ArrayList<Int>()
                var acc = 0.0
                for (w in weights) { xs.add(left + (acc / total * inner).toInt()); acc += w }
                xs.add(left + inner)

                fun rowText(baseline: Int, i: Int, text: String, font: Font, fg: Color, right: Boolean) {
                    val cw = xs[i + 1] - xs[i] - 2
                    val clip = g2.clip
                    g2.clipRect(xs[i], baseline - rowH, cw, rowH + 2)
                    g2.font = font
                    g2.color = fg
                    val tw = g2.fontMetrics.stringWidth(text)
                    g2.drawString(text, if (right) xs[i] + cw - tw - 1 else xs[i] + 1, baseline)
                    g2.clip = clip
                }

                // başlık
                g2.font = bold.deriveFont(fontPx * 1.4f)
                g2.color = color(theme.accent)
                val title = c.title.ifEmpty { c.source.ifEmpty { "Report" } }
                g2.drawString(title, left, y + (fontPx * 1.2f).toInt())
                y += (fontPx * 2.1f).toInt()

                // sütun başlıkları
                g2.color = color(theme.header)
                g2.fillRect(left, y, inner, rowH)
                columns.forEachIndexed { i, f ->
                    rowText(y + rowH - 3, i, f.caption?.takeIf { it.isNotBlank() } ?: f.name.replaceFirstChar { it.uppercase() }, bold, color(theme.headerText), f.type == "Number")
                }
                y += rowH + 2

                fun sampleValue(f: FieldInfo, n: Int) = when (f.type) {
                    "Number" -> "%,.2f".format(java.util.Locale.US, 1250.0 * n + 40.5)
                    "Date" -> "0${n}.03.2026"
                    "Boolean" -> if (n % 2 == 0) "Yes" else "No"
                    else -> "Sample $n"
                }
                fun footerRow(label: String, right: Boolean = true) {
                    g2.color = color(theme.tint)
                    g2.fillRect(left, y, inner, rowH)
                    rowText(y + rowH - 3, 0, label, bold, Color.DARK_GRAY, false)
                    var free = 0
                    for ((field, kinds) in c.summaries) {
                        val index = columns.indexOfFirst { it.name == field }.takeIf { it >= 0 } ?: (++free).coerceAtMost(columns.size - 1)
                        rowText(y + rowH - 3, index, kinds.joinToString(" ") { if (it == "Count") "n" else "Σ" }, bold, Color.DARK_GRAY, right)
                    }
                    y += rowH + 2
                }

                val rowsPerGroup = if (c.groups.isEmpty()) 5 else 2
                val groupCount = if (c.groups.isEmpty()) 1 else 2
                for (gi in 0 until groupCount) {
                    c.groups.forEachIndexed { level, group ->
                        val last = level == c.groups.lastIndex
                        if (c.kind == WizardKind.Summary && last) return@forEachIndexed
                        g2.color = color(theme.tint)
                        g2.fillRect(left + level * 4, y, inner - level * 4, rowH)
                        g2.font = bold
                        g2.color = color(theme.accent)
                        g2.drawString("${group.caption ?: group.name}: ${sampleValue(group, gi + 1)}", left + level * 4 + 2, y + rowH - 3)
                        y += rowH + 2
                    }
                    if (c.kind != WizardKind.Summary) {
                        for (r in 0 until rowsPerGroup) {
                            if (c.zebra && r % 2 == 1) { g2.color = color(theme.zebra); g2.fillRect(left, y, inner, rowH) }
                            columns.forEachIndexed { i, f -> rowText(y + rowH - 3, i, sampleValue(f, r + 1), small, Color.DARK_GRAY, f.type == "Number") }
                            y += rowH
                        }
                        y += 2
                    }
                    if (c.groups.isNotEmpty() && c.summaries.isNotEmpty()) {
                        footerRow(if (c.kind == WizardKind.Summary) sampleValue(c.groups.last(), gi + 1) else "Total")
                    }
                }
                if (c.summaries.isNotEmpty()) footerRow("Grand total")

                // sayfa altlığı
                if (c.pageNumbers) {
                    g2.font = small.deriveFont(fontPx * 0.9f)
                    g2.color = Color.GRAY
                    val text = "Page 1 / 3"
                    g2.drawString(text, x0 + pageW - pad - g2.fontMetrics.stringWidth(text), y0 + pageH - pad / 2)
                }
            } finally {
                g2.dispose()
            }
        }
    }
}

/** Sihirbazın seçimlerinden raporun kökü (JSON ağacı). */
internal object ReportWizardBuilder {
    /** Sütun genişliğinin ağırlığı: metin geniş, sayı ve tarih orta, evet/hayır dar. */
    fun weight(field: FieldInfo): Double = when (field.type) {
        "Boolean" -> 0.6
        "Number" -> 1.0
        "Date" -> 1.0
        else -> 1.6
    }

    fun build(choices: WizardChoices, name: String?): MutableMap<String, Any?> {
        val theme = choices.theme
        val summaryKind = choices.kind == WizardKind.Summary
        val page = linkedMapOf<String, Any?>("size" to "A4", "orientation" to if (choices.landscape) "Landscape" else "Portrait")
        val width = (if (choices.landscape) 297.0 else 210.0) - 30.0
        val columns = choices.included.ifEmpty { listOf(FieldInfo("", "String", null)) }

        // Sütunlar: ağırlıkla orantılı genişlik; x konumları toplamdan.
        val weights = columns.map { weight(it) }
        val totalWeight = weights.sum()
        val xs = ArrayList<Double>()
        val ws = ArrayList<Double>()
        var acc = 0.0
        for (w in weights) {
            val x = mm(acc / totalWeight * width)
            acc += w
            xs.add(x)
            ws.add(mm(acc / totalWeight * width - x))
        }

        fun caption(field: FieldInfo) = field.caption?.takeIf { it.isNotBlank() } ?: field.name.replaceFirstChar { it.uppercase() }
        fun format(field: FieldInfo) = field.format?.takeIf { it.isNotBlank() } ?: when (field.type) {
            "Number" -> "N2"
            "Date" -> "d"
            else -> null
        }

        fun text(x: Double, y: Double, w: Double, value: String, configure: MutableMap<String, Any?>.() -> Unit = {}) =
            ReportModel.textItem(x, y, w, 6.0, value).apply(configure)

        /** Özet satırı: alanın sütununun altına (sütun yoksa sırayla). [prefix] ilk sütuna yazılır. */
        fun summaryRow(prefix: String): ArrayList<Any?> {
            // İlk sütunun kendi toplamı varsa ön ek yazılmaz (üst üste binmesin).
            val firstHasTotal = choices.summaries.keys.any { columns.indexOfFirst { f -> f.name == it } == 0 }
            val items = arrayListOf<Any?>()
            if (!firstHasTotal) items.add(text(0.0, 0.0, ws[0], prefix) { put("bold", true) })
            var free = 0
            for ((field, kinds) in choices.summaries) {
                val column = columns.indexOfFirst { it.name == field }.takeIf { it >= 0 } ?: (++free).coerceAtMost(columns.size - 1)
                val expression = kinds.joinToString("  ") { kind -> if (kind == "Count") "{Count()}" else "{$kind([$field])}" }
                items.add(text(xs[column], 0.0, ws[column], expression) {
                    put("align", "Right")
                    put("bold", true)
                    if (kinds.none { it == "Count" }) put("format", columns[column].let { f -> format(f) ?: "N2" })
                })
            }
            return items
        }

        val root = linkedMapOf<String, Any?>()
        name?.let { root["name"] = it }
        root["title"] = choices.title.ifEmpty { null }
        root["dataSource"] = choices.source
        root["page"] = page
        if (choices.zebra) root["styles"] = linkedMapOf<String, Any?>("Zebra" to linkedMapOf<String, Any?>("background" to theme.zebra))
        root["reportHeader"] = linkedMapOf<String, Any?>("height" to 12.0, "items" to arrayListOf<Any?>(
            text(0.0, 0.0, width, choices.title.ifEmpty { choices.source }) { put("height", 10.0); put("fontSize", 16.0); put("bold", true); put("color", theme.accent) },
        ))
        root["pageHeader"] = linkedMapOf<String, Any?>("height" to 7.0, "items" to ArrayList<Any?>(columns.mapIndexed { i, field ->
            text(xs[i], 0.0, ws[i], caption(field)) {
                put("bold", true)
                put("background", theme.header)
                put("color", theme.headerText)
                if (field.type == "Number") put("align", "Right")
                put("sortField", "[${field.name}]")
            }
        }))
        root["groups"] = ArrayList<Any?>(choices.groups.mapIndexed { level, group ->
            val innermost = level == choices.groups.lastIndex
            val hasTotals = choices.summaries.isNotEmpty()
            val group0 = linkedMapOf<String, Any?>("expression" to "[${group.name}]")
            // Özet raporunda en içteki grup tek satırdır: başlık yok, altlık grubun değerini ve toplamlarını taşır.
            if (!(summaryKind && innermost)) {
                group0["header"] = linkedMapOf<String, Any?>("height" to 8.0, "items" to arrayListOf<Any?>(
                    text(level * 4.0, 1.0, width - level * 4.0, "${caption(group)}: {[${group.name}]}") {
                        put("bold", true)
                        put("fontSize", 10.0)
                        put("background", theme.tint)
                        put("color", theme.accent)
                        put("bookmark", "{[${group.name}]}")
                    },
                ))
            }
            if (hasTotals)
                group0["footer"] = linkedMapOf<String, Any?>("height" to 7.0, "items" to summaryRow(if (summaryKind && innermost) "{[${group.name}]}" else "Total"))
            group0
        })
        // Özet raporunda alan satırı yok (yalnızca gruplar ve toplamlar).
        if (!summaryKind) {
            root["detail"] = linkedMapOf<String, Any?>("height" to 6.0, "items" to ArrayList<Any?>(columns.mapIndexed { i, field ->
                text(xs[i], 0.0, ws[i], if (field.name.isEmpty()) "" else "{[${field.name}]}") {
                    format(field)?.let { put("format", it) }
                    if (field.type == "Number") put("align", "Right")
                }
            })).apply { if (choices.zebra) put("evenStyle", "Zebra") }
        }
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
