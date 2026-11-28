// ReportStyleDialogs.kt: adlı biçimler (Styles) ve öğenin biçimlendirme kuralları (Formatting Rules) diyalogları.
package com.canfx.canfxgen.report

import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.Messages
import com.intellij.ui.OnePixelSplitter
import com.intellij.ui.ToolbarDecorator
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextField
import com.intellij.ui.table.JBTable
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.Component
import java.awt.Dimension
import javax.swing.DefaultCellEditor
import javax.swing.DefaultListModel
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.JTable
import javax.swing.ListSelectionModel
import javax.swing.table.AbstractTableModel
import javax.swing.table.TableCellEditor

/**
 * Styles: solda biçim adları (ekle, yeniden adlandır, sil), sağda seçili biçimin Property Grid'i. Değişiklikler kopyada
 * yapılır; OK ile [result] rapora yazılır. Yeniden adlandırılan biçimi kullanan öğeler ve kurallar da güncellenir
 * ([renames]: eski ad → yeni ad).
 */
internal class ReportStylesDialog(project: Project, styles: Map<String, Any?>) : DialogWrapper(project) {
    val result: MutableMap<String, Any?> = LinkedHashMap<String, Any?>().apply {
        styles.forEach { (name, value) -> put(name, ReportModel.deepCopy(value).mutableObj() ?: linkedMapOf<String, Any?>()) }
    }
    val renames = LinkedHashMap<String, String>()

    private val names = DefaultListModel<String>().apply { result.keys.forEach(::addElement) }
    private val list = JBList(names).apply { selectionMode = ListSelectionModel.SINGLE_SELECTION }
    private val properties = PropertyTable({ }, { _, current -> current })

    init {
        title = "Styles"
        list.addListSelectionListener { if (!it.valueIsAdjusting) showSelected() }
        init()
        if (!names.isEmpty) list.selectedIndex = 0
    }

    private fun showSelected() {
        val style = list.selectedValue?.let { result[it].mutableObj() }
        properties.show(if (style == null) emptyList() else ReportPropertySpecs.style(style))
    }

    private fun add() {
        var index = names.size() + 1
        while (result.keys.any { it.equals("Style$index", ignoreCase = true) }) index++
        val name = Messages.showInputDialog(contentPanel, "Style name:", "Add Style", null, "Style$index", null)?.trim() ?: return
        if (name.isEmpty() || result.keys.any { it.equals(name, ignoreCase = true) }) return
        result[name] = linkedMapOf<String, Any?>()
        names.addElement(name)
        list.selectedIndex = names.size() - 1
    }

    private fun rename() {
        val old = list.selectedValue ?: return
        val name = Messages.showInputDialog(contentPanel, "Style name:", "Rename Style", null, old, null)?.trim() ?: return
        if (name.isEmpty() || name == old || result.keys.any { it.equals(name, ignoreCase = true) && it != old }) return
        val copy = LinkedHashMap<String, Any?>()
        result.forEach { (k, v) -> copy[if (k == old) name else k] = v }
        result.clear()
        result.putAll(copy)
        renames.entries.firstOrNull { it.value == old }?.setValue(name) ?: renames.put(old, name)
        names.set(list.selectedIndex, name)
    }

    private fun remove() {
        val name = list.selectedValue ?: return
        result.remove(name)
        names.removeElement(name)
        if (!names.isEmpty) list.selectedIndex = 0 else showSelected()
    }

    override fun createCenterPanel(): JComponent {
        val left = ToolbarDecorator.createDecorator(list)
            .setAddAction { add() }
            .setRemoveAction { remove() }
            .setEditAction { rename() }
            .disableUpDownActions()
            .createPanel()
        return OnePixelSplitter(false, 0.35f).apply {
            firstComponent = left
            secondComponent = JBScrollPane(properties)
            preferredSize = Dimension(JBUI.scale(620), JBUI.scale(380))
        }
    }

    companion object {
        /** Biçimin adı değişince öğelerdeki `style` ve kurallardaki `style` değerleri de değişir. */
        fun applyRenames(model: ReportModel, renames: Map<String, String>, removed: Set<String>) {
            if (renames.isEmpty() && removed.isEmpty()) return
            fun fix(target: MutableMap<String, Any?>) {
                val name = target.text("style") ?: return
                renames.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.let { target["style"] = it.value; return }
                if (removed.any { it.equals(name, ignoreCase = true) }) target.remove("style")
            }
            model.bands().forEach { band ->
                ReportModel.items(band.band).mapNotNull { it.mutableObj() }.forEach { item ->
                    fix(item)
                    item["rules"].mutableArr().orEmpty().mapNotNull { it.mutableObj() }.forEach { rule ->
                        renames.entries.firstOrNull { it.key.equals(rule.text("style"), ignoreCase = true) }?.let { rule["style"] = it.value }
                    }
                }
            }
        }
    }
}

/**
 * Formatting Rules: tabloda koşul + biçim; koşul hücresindeki "…" Expression Editor'ü açar. Sıra önemli (sonraki kural
 * öncekini ezer): yukarı / aşağı taşınır.
 */
internal class ReportRulesDialog(
    project: Project,
    rules: List<Any?>,
    private val styles: List<String>,
    private val openExpression: (String) -> String?,
) : DialogWrapper(project) {
    val result: MutableList<MutableMap<String, Any?>> = rules.mapNotNull { ReportModel.deepCopy(it).mutableObj() }.toMutableList()

    private val tableModel = object : AbstractTableModel() {
        override fun getRowCount() = result.size
        override fun getColumnCount() = 3
        override fun getColumnName(column: Int) = when (column) {
            0 -> "Condition"
            1 -> "Style"
            else -> "Visible"
        }
        override fun isCellEditable(row: Int, column: Int) = true
        override fun getValueAt(row: Int, column: Int): Any = when (column) {
            2 -> (result[row]["visible"] as? Boolean)?.toString() ?: ""
            else -> result[row].text(if (column == 0) "condition" else "style") ?: ""
        }
        override fun setValueAt(value: Any?, row: Int, column: Int) {
            val text = value?.toString()?.trim() ?: ""
            when (column) {
                // Görünürlük: boş (değiştirmez), true (gösterir), false (gizler)
                2 -> text.toBooleanStrictOrNull().let { if (it == null) result[row].remove("visible") else result[row]["visible"] = it }
                // Görünürlüğü olan kuralın biçimi boş kalabilir
                1 -> if (text.isEmpty()) result[row].remove("style") else result[row]["style"] = text
                else -> result[row]["condition"] = text
            }
            fireTableRowsUpdated(row, row)
        }
    }

    private val table = object : JBTable(tableModel) {
        override fun getCellEditor(row: Int, column: Int): TableCellEditor =
            when (column) {
                1 -> DefaultCellEditor(ComboBox((listOf("") + styles).toTypedArray()))
                2 -> DefaultCellEditor(ComboBox(arrayOf("", "true", "false")))
                else -> ConditionEditor()
            }
    }

    init {
        title = "Formatting Rules"
        table.putClientProperty("terminateEditOnFocusLost", true)
        table.columnModel.getColumn(0).preferredWidth = JBUI.scale(320)
        init()
    }

    private fun move(delta: Int) {
        val row = table.selectedRow
        val target = row + delta
        if (row < 0 || target !in result.indices) return
        result.add(target, result.removeAt(row))
        tableModel.fireTableDataChanged()
        table.selectionModel.setSelectionInterval(target, target)
    }

    override fun createCenterPanel(): JComponent {
        val panel = ToolbarDecorator.createDecorator(table)
            .setAddAction {
                result.add(linkedMapOf("condition" to "RowNumber() % 2 = 0", "style" to (styles.firstOrNull() ?: "")))
                tableModel.fireTableDataChanged()
                table.selectionModel.setSelectionInterval(result.size - 1, result.size - 1)
            }
            .setRemoveAction {
                val row = table.selectedRow
                if (row >= 0) {
                    result.removeAt(row)
                    tableModel.fireTableDataChanged()
                }
            }
            .setMoveUpAction { move(-1) }
            .setMoveDownAction { move(1) }
            .createPanel()
        return JPanel(BorderLayout()).apply {
            add(panel, BorderLayout.CENTER)
            if (styles.isEmpty())
                add(com.intellij.ui.components.JBLabel("Add a style first (toolbar: Styles…), or use only Visible to hide / show.").apply { border = JBUI.Borders.emptyTop(6) }, BorderLayout.SOUTH)
            preferredSize = Dimension(JBUI.scale(560), JBUI.scale(300))
        }
    }

    /** Koşul hücresi: metin + "…" (Expression Editor). */
    private inner class ConditionEditor : javax.swing.AbstractCellEditor(), TableCellEditor {
        private val field = JBTextField()
        private val panel = JPanel(BorderLayout()).apply {
            add(field, BorderLayout.CENTER)
            add(javax.swing.JButton("…").apply {
                margin = JBUI.insets(0, 4)
                addActionListener {
                    openExpression(field.text)?.let {
                        field.text = it
                        stopCellEditing()
                    }
                }
            }, BorderLayout.EAST)
        }

        override fun getCellEditorValue(): Any = field.text

        override fun getTableCellEditorComponent(table: JTable, value: Any?, isSelected: Boolean, row: Int, column: Int): Component {
            field.text = value?.toString() ?: ""
            return panel
        }
    }
}
