// ReportRuleSheetDialog.kt: kural sayfası (DevExpress'teki FormattingRuleSheet): adlı kurallar; öğeler adıyla kullanır.
package com.canfx.canfxgen.report

import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.table.JBTable
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.FlowLayout
import javax.swing.DefaultCellEditor
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.table.AbstractTableModel

/**
 * Kural sayfası: her satır bir adlı kural (ad, koşul, biçim, görünür). Öğelerin "Rules from rule sheet" özelliğine ad yazılır.
 * Kopyada düzenlenir; OK ile [result] (ad → kural; boşsa alan silinir).
 */
internal class ReportRuleSheetDialog(
    project: Project,
    sheet: Map<String, Any?>,
    styles: List<String>,
    private val openExpression: (String) -> String?,
) : DialogWrapper(project) {
    private val rows: MutableList<Pair<String, MutableMap<String, Any?>>> =
        sheet.entries.map { (name, rule) -> name to (ReportModel.deepCopy(rule).mutableObj() ?: linkedMapOf()) }.toMutableList()

    val result: LinkedHashMap<String, Any?>
        get() = LinkedHashMap<String, Any?>().apply {
            rows.filter { it.first.isNotBlank() && !it.second.text("condition").isNullOrBlank() }.forEach { (name, rule) -> put(name.trim(), rule) }
        }

    private val columns = listOf("Name", "Condition", "Style", "Visible (true / false / empty)")

    private val tableModel = object : AbstractTableModel() {
        override fun getRowCount() = rows.size
        override fun getColumnCount() = columns.size
        override fun getColumnName(column: Int) = columns[column]
        override fun isCellEditable(row: Int, column: Int) = true
        override fun getValueAt(row: Int, column: Int): Any = when (column) {
            0 -> rows[row].first
            1 -> rows[row].second.text("condition") ?: ""
            2 -> rows[row].second.text("style") ?: ""
            else -> rows[row].second["visible"]?.toString() ?: ""
        }

        override fun setValueAt(value: Any?, row: Int, column: Int) {
            val text = value?.toString()?.trim().orEmpty()
            val rule = rows[row].second
            when (column) {
                0 -> rows[row] = text to rule
                1 -> rule["condition"] = text
                2 -> if (text.isEmpty()) rule.remove("style") else rule["style"] = text
                else -> when (text.lowercase()) {
                    "true" -> rule["visible"] = true
                    "false" -> rule["visible"] = false
                    else -> rule.remove("visible")
                }
            }
            fireTableRowsUpdated(row, row)
        }
    }

    private val table = JBTable(tableModel).apply {
        columnModel.getColumn(2).cellEditor = DefaultCellEditor(ComboBox((listOf("") + styles).toTypedArray()))
    }

    init {
        title = "Rule Sheet"
        init()
    }

    override fun createCenterPanel(): JComponent = JPanel(BorderLayout()).apply {
        add(JBScrollPane(table).apply { preferredSize = Dimension(JBUI.scale(760), JBUI.scale(220)) }, BorderLayout.CENTER)
        add(JPanel(FlowLayout(FlowLayout.LEFT)).apply {
            add(JButton("Add").apply {
                addActionListener {
                    table.cellEditor?.stopCellEditing()
                    var index = rows.size + 1
                    while (rows.any { it.first.equals("Rule$index", ignoreCase = true) }) index++
                    rows.add("Rule$index" to linkedMapOf<String, Any?>("condition" to ""))
                    tableModel.fireTableDataChanged()
                }
            })
            add(JButton("Remove").apply {
                addActionListener {
                    table.cellEditor?.stopCellEditing()
                    table.selectedRow.takeIf { it >= 0 }?.let { rows.removeAt(it); tableModel.fireTableDataChanged() }
                }
            })
            add(JButton("Condition…").apply {
                addActionListener {
                    val row = table.selectedRow.takeIf { it >= 0 } ?: return@addActionListener
                    table.cellEditor?.stopCellEditing()
                    openExpression(rows[row].second.text("condition") ?: "")?.let { rows[row].second["condition"] = it; tableModel.fireTableRowsUpdated(row, row) }
                }
            })
        }, BorderLayout.SOUTH)
    }

    override fun doOKAction() {
        table.cellEditor?.stopCellEditing()
        super.doOKAction()
    }
}
