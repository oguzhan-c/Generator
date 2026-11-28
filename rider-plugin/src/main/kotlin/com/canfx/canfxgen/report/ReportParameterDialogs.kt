// ReportParameterDialogs.kt: parametre düzenleyicisi (Edit Parameters) ve görsel filtre düzenleyicisi (Filter Editor).
package com.canfx.canfxgen.report

import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.Messages
import com.intellij.ui.OnePixelSplitter
import com.intellij.ui.ToolbarDecorator
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.table.JBTable
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.FlowLayout
import javax.swing.DefaultCellEditor
import javax.swing.DefaultListModel
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.ListSelectionModel
import javax.swing.table.AbstractTableModel

/**
 * Edit Parameters (DevExpress'teki gibi): solda parametreler (ekle, yeniden adlandır, sil, sırala), sağda seçili
 * parametrenin özellikleri. Değişiklikler kopyada; OK ile [result] rapora yazılır.
 */
internal class ReportParametersDialog(
    project: Project,
    parameters: List<Any?>,
    private val fields: List<String>,
    private val sources: List<String>,
) : DialogWrapper(project) {
    val result: MutableList<MutableMap<String, Any?>> = parameters.mapNotNull { ReportModel.deepCopy(it).mutableObj() }.toMutableList()

    private val names = DefaultListModel<String>().apply { result.forEach { addElement(it.text("name") ?: "") } }
    private val list = JBList(names).apply { selectionMode = ListSelectionModel.SINGLE_SELECTION }
    private val properties = PropertyTable({ refreshNames() }, { _, current -> current })

    init {
        title = "Parameters"
        list.addListSelectionListener { if (!it.valueIsAdjusting) showSelected() }
        init()
        if (!names.isEmpty) list.selectedIndex = 0
    }

    private fun refreshNames() {
        result.forEachIndexed { i, p -> if (i < names.size() && names[i] != (p.text("name") ?: "")) names.set(i, p.text("name") ?: "") }
    }

    private fun showSelected() {
        val parameter = result.getOrNull(list.selectedIndex)
        properties.show(if (parameter == null) emptyList() else ReportPropertySpecs.parameter(parameter, fields, sources))
    }

    private fun add() {
        var index = result.size + 1
        while (result.any { it.text("name").equals("parameter$index", ignoreCase = true) }) index++
        val name = Messages.showInputDialog(contentPanel, "Parameter name:", "Add Parameter", null, "parameter$index", null)?.trim() ?: return
        if (!Regex("[A-Za-z_][A-Za-z0-9_]*").matches(name) || result.any { it.text("name").equals(name, ignoreCase = true) }) return
        result.add(linkedMapOf("name" to name, "type" to "String"))
        names.addElement(name)
        list.selectedIndex = names.size() - 1
    }

    private fun remove() {
        val index = list.selectedIndex.takeIf { it >= 0 } ?: return
        result.removeAt(index)
        names.remove(index)
        if (!names.isEmpty) list.selectedIndex = minOf(index, names.size() - 1) else showSelected()
    }

    private fun move(delta: Int) {
        val index = list.selectedIndex
        val target = index + delta
        if (index < 0 || target !in result.indices) return
        result.add(target, result.removeAt(index))
        names.add(target, names.remove(index))
        list.selectedIndex = target
    }

    override fun createCenterPanel(): JComponent {
        val left = ToolbarDecorator.createDecorator(list)
            .setAddAction { add() }
            .setRemoveAction { remove() }
            .setMoveUpAction { move(-1) }
            .setMoveDownAction { move(1) }
            .createPanel()
        return OnePixelSplitter(false, 0.32f).apply {
            firstComponent = left
            secondComponent = JBScrollPane(properties)
            preferredSize = Dimension(JBUI.scale(680), JBUI.scale(420))
        }
    }
}

/**
 * Filter Editor (DevExpress'teki gibi): koşul satırları (alan, işlem, değer) "hepsi" ya da "herhangi biri" ile
 * birleşir; alttaki ifade önizlemesi düzenlenebilir ve [result] olur. Değerde `?parametre` ya da `[alan]` yazılabilir.
 */
internal class ReportFilterDialog(
    project: Project,
    private val fields: List<FieldInfo>,
    expression: String,
) : DialogWrapper(project) {
    private data class Condition(var field: String, var operator: String, var value: String)

    private val conditions = ArrayList<Condition>()
    private val match = ComboBox(arrayOf("All conditions (and)", "Any condition (or)"))
    private val preview = JBTextArea(expression, 4, 60).apply { lineWrap = true }
    private var edited = expression.isNotBlank()

    var result: String = expression
        private set

    private val tableModel = object : AbstractTableModel() {
        private val columns = listOf("Field", "Operator", "Value")
        override fun getRowCount() = conditions.size
        override fun getColumnCount() = 3
        override fun getColumnName(column: Int) = columns[column]
        override fun isCellEditable(row: Int, column: Int) = column != 2 || conditions[row].operator !in NO_VALUE
        override fun getValueAt(row: Int, column: Int): Any = when (column) {
            0 -> conditions[row].field
            1 -> conditions[row].operator
            else -> conditions[row].value
        }

        override fun setValueAt(value: Any?, row: Int, column: Int) {
            val text = value?.toString() ?: ""
            when (column) {
                0 -> conditions[row].field = text
                1 -> conditions[row].operator = text
                else -> conditions[row].value = text
            }
            fireTableRowsUpdated(row, row)
            regenerate()
        }
    }

    private val table = JBTable(tableModel).apply {
        columnModel.getColumn(0).cellEditor = DefaultCellEditor(ComboBox(fields.map { it.name }.toTypedArray()))
        columnModel.getColumn(1).cellEditor = DefaultCellEditor(ComboBox(OPERATORS.toTypedArray()))
        putClientProperty("terminateEditOnFocusLost", true)
    }

    init {
        title = "Filter Editor"
        match.addActionListener { regenerate() }
        init()
    }

    /** Satırlardan ifade; satır yoksa önizleme (eldeki ifade) olduğu gibi kalır. */
    private fun regenerate() {
        if (conditions.isEmpty()) return
        val joiner = if (match.selectedIndex == 1) " or " else " and "
        val parts = conditions.filter { it.field.isNotBlank() }.map { condition(it) }
        preview.text = if (parts.size > 1) parts.joinToString(joiner) { "($it)" } else parts.firstOrNull() ?: ""
        edited = true
    }

    private fun condition(c: Condition): String {
        val field = "[${c.field}]"
        val type = fields.firstOrNull { it.name == c.field }?.type ?: "String"
        fun literal(text: String): String {
            val t = text.trim()
            return when {
                t.startsWith("?") || t.startsWith("[") -> t
                type == "Number" && t.replace(',', '.').toDoubleOrNull() != null -> t.replace(',', '.')
                type == "Boolean" && t.lowercase() in setOf("true", "false") -> t.lowercase()
                else -> "'" + t.replace("'", "''") + "'"
            }
        }
        fun list() = c.value.split(';').map { it.trim() }.filter { it.isNotEmpty() }.joinToString(", ") { literal(it) }
        return when (c.operator) {
            "Contains" -> "Contains($field, ${literal(c.value)})"
            "Does not contain" -> "not Contains($field, ${literal(c.value)})"
            "Starts with" -> "StartsWith($field, ${literal(c.value)})"
            "Ends with" -> "EndsWith($field, ${literal(c.value)})"
            "Is null" -> "IsNull($field)"
            "Is not null" -> "not IsNull($field)"
            "Between" -> "$field between (${list()})"
            "In list" -> "$field in (${list()})"
            "Not in list" -> "$field not in (${list()})"
            else -> "$field ${c.operator} ${literal(c.value)}"
        }
    }

    override fun createCenterPanel(): JComponent {
        val rows = ToolbarDecorator.createDecorator(table)
            .setAddAction {
                conditions.add(Condition(fields.firstOrNull()?.name ?: "", "=", ""))
                tableModel.fireTableDataChanged()
                regenerate()
            }
            .setRemoveAction {
                table.selectedRow.takeIf { it >= 0 }?.let { conditions.removeAt(it) }
                tableModel.fireTableDataChanged()
                regenerate()
            }
            .disableUpDownActions()
            .createPanel()
        return JPanel(BorderLayout(0, JBUI.scale(6))).apply {
            add(JPanel(FlowLayout(FlowLayout.LEFT, 0, 0)).apply { add(JLabel("Match: ")); add(match) }, BorderLayout.NORTH)
            add(rows, BorderLayout.CENTER)
            add(JPanel(BorderLayout()).apply {
                add(JLabel("Expression (Between / In: values separated by ';'):"), BorderLayout.NORTH)
                add(JBScrollPane(preview), BorderLayout.CENTER)
            }, BorderLayout.SOUTH)
            preferredSize = Dimension(JBUI.scale(640), JBUI.scale(400))
        }
    }

    override fun doOKAction() {
        if (table.isEditing) table.cellEditor?.stopCellEditing()
        result = preview.text.trim()
        super.doOKAction()
    }

    private companion object {
        val OPERATORS = listOf("=", "<>", "<", "<=", ">", ">=", "Contains", "Does not contain", "Starts with", "Ends with", "Between", "In list", "Not in list", "Is null", "Is not null")
        val NO_VALUE = setOf("Is null", "Is not null")
    }
}
