// ReportTableDialog.kt: tablo öğesinin satırları ve hücreleri (DevExpress'teki tablo hücresi düzenleme): birleştirme dahil.
package com.canfx.canfxgen.report

import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.ui.IdeBorderFactory
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.table.JBTable
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.GridLayout
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.ListSelectionModel
import javax.swing.table.AbstractTableModel

/**
 * Tablo düzenleyicisi: üstte satırlar (yükseklik, başlık, satır başına tekrar, arka plan, kalın), altta seçili satırın
 * hücreleri (metin ya da `{ifade}`, sütun / satır birleştirme, hiza, kalın, renk, arka plan, biçim). Satır birleştiren
 * hücrenin kapladığı alt satırlarda o sütunlar için hücre yazılmaz (alt satırın hücreleri yanındaki sütundan başlar).
 * Kopyada düzenlenir; OK ile [result].
 */
internal class ReportTableDialog(project: Project, item: Map<String, Any?>, private val openExpression: (String) -> String?) : DialogWrapper(project) {
    private val rows: MutableList<MutableMap<String, Any?>> =
        item["rows"].mutableArr().orEmpty().mapNotNull { ReportModel.deepCopy(it).mutableObj() }.toMutableList()
    private val columnCount = maxOf(1, item["columns"].mutableArr()?.size ?: 1)

    val result: ArrayList<Any?> get() = ArrayList<Any?>(rows)

    private val rowKeys = listOf("height" to "Height (mm)", "header" to "Header", "repeat" to "Repeat per row", "background" to "Background", "bold" to "Bold")
    private val cellKeys = listOf(
        "text" to "Text / {expression}", "colSpan" to "Col span", "rowSpan" to "Row span", "align" to "Align (Left, Center, Right)",
        "bold" to "Bold", "color" to "Color", "background" to "Background", "format" to "Format",
    )
    private val flags = setOf("header", "repeat", "bold")

    private fun cells(row: Int): MutableList<Any?> {
        val target = rows.getOrNull(row) ?: return arrayListOf()
        return target["cells"].mutableArr() ?: arrayListOf<Any?>().also { target["cells"] = it }
    }

    private val rowModel = object : AbstractTableModel() {
        override fun getRowCount() = rows.size
        override fun getColumnCount() = rowKeys.size + 1
        override fun getColumnName(column: Int) = if (column == 0) "#" else rowKeys[column - 1].second
        override fun getColumnClass(column: Int): Class<*> = if (column > 0 && rowKeys[column - 1].first in flags) java.lang.Boolean::class.java else String::class.java
        override fun isCellEditable(row: Int, column: Int) = column > 0
        override fun getValueAt(row: Int, column: Int): Any {
            if (column == 0) return (row + 1).toString()
            val key = rowKeys[column - 1].first
            val value = rows[row][key]
            return when {
                key in flags -> value as? Boolean ?: false
                key == "height" -> ReportJson.number((value as? Number)?.toDouble() ?: 6.0)
                else -> value?.toString() ?: ""
            }
        }

        override fun setValueAt(value: Any?, row: Int, column: Int) {
            val key = rowKeys[column - 1].first
            val target = rows[row]
            when {
                key in flags -> if (value == true) target[key] = true else target.remove(key)
                key == "height" -> value?.toString()?.replace(',', '.')?.toDoubleOrNull()?.let { target[key] = it }
                else -> value?.toString()?.trim().orEmpty().let { if (it.isEmpty()) target.remove(key) else target[key] = it }
            }
            fireTableRowsUpdated(row, row)
        }
    }

    private val rowTable = JBTable(rowModel).apply { setSelectionMode(ListSelectionModel.SINGLE_SELECTION) }

    private val cellModel = object : AbstractTableModel() {
        private val row get() = rowTable.selectedRow
        override fun getRowCount() = if (row < 0) 0 else cells(row).size
        override fun getColumnCount() = cellKeys.size + 1
        override fun getColumnName(column: Int) = if (column == 0) "#" else cellKeys[column - 1].second
        override fun getColumnClass(column: Int): Class<*> = if (column > 0 && cellKeys[column - 1].first in flags) java.lang.Boolean::class.java else String::class.java
        override fun isCellEditable(row: Int, column: Int) = column > 0
        override fun getValueAt(row: Int, column: Int): Any {
            if (column == 0) return (row + 1).toString()
            val cell = cells(this.row).getOrNull(row).mutableObj() ?: return ""
            val key = cellKeys[column - 1].first
            val value = cell[key]
            return when {
                key in flags -> value as? Boolean ?: false
                key == "colSpan" || key == "rowSpan" -> ((value as? Number)?.toInt() ?: 1).toString()
                else -> value?.toString() ?: ""
            }
        }

        override fun setValueAt(value: Any?, row: Int, column: Int) {
            val cell = cells(this.row).getOrNull(row).mutableObj() ?: return
            val key = cellKeys[column - 1].first
            when {
                key in flags -> if (value == true) cell[key] = true else cell.remove(key)
                key == "colSpan" || key == "rowSpan" -> {
                    val span = value?.toString()?.trim()?.toIntOrNull()
                    if (span == null || span <= 1) cell.remove(key) else cell[key] = span
                }
                // Metin boş da olabilir (boş hücre).
                key == "text" -> cell[key] = value?.toString().orEmpty()
                else -> value?.toString()?.trim().orEmpty().let { if (it.isEmpty()) cell.remove(key) else cell[key] = it }
            }
            fireTableRowsUpdated(row, row)
        }
    }

    private val cellTable = JBTable(cellModel).apply { setSelectionMode(ListSelectionModel.SINGLE_SELECTION) }

    init {
        title = "Edit Table Cells"
        rowTable.selectionModel.addListSelectionListener { if (!it.valueIsAdjusting) cellModel.fireTableDataChanged() }
        if (rows.isNotEmpty()) rowTable.setRowSelectionInterval(0, 0)
        init()
    }

    private fun stop() {
        rowTable.cellEditor?.stopCellEditing()
        cellTable.cellEditor?.stopCellEditing()
    }

    private fun moveRow(delta: Int) {
        stop()
        val i = rowTable.selectedRow
        val j = i + delta
        if (i < 0 || j !in rows.indices) return
        rows.add(j, rows.removeAt(i))
        rowModel.fireTableDataChanged()
        rowTable.setRowSelectionInterval(j, j)
    }

    private fun button(text: String, action: () -> Unit) = JButton(text).apply { addActionListener { stop(); action() } }

    override fun createCenterPanel(): JComponent = JPanel(GridLayout(2, 1, 0, JBUI.scale(8))).apply {
        add(JPanel(BorderLayout()).apply {
            border = IdeBorderFactory.createTitledBorder("Rows")
            add(JBScrollPane(rowTable).apply { preferredSize = Dimension(JBUI.scale(760), JBUI.scale(150)) }, BorderLayout.CENTER)
            add(JPanel(FlowLayout(FlowLayout.LEFT)).apply {
                add(button("Add Row") {
                    rows.add(linkedMapOf<String, Any?>("cells" to ArrayList<Any?>((1..columnCount).map { linkedMapOf<String, Any?>("text" to "") })))
                    rowModel.fireTableDataChanged()
                    rowTable.setRowSelectionInterval(rows.size - 1, rows.size - 1)
                })
                add(button("Remove Row") {
                    rowTable.selectedRow.takeIf { it >= 0 }?.let { rows.removeAt(it); rowModel.fireTableDataChanged(); cellModel.fireTableDataChanged() }
                })
                add(button("Move Up") { moveRow(-1) })
                add(button("Move Down") { moveRow(1) })
            }, BorderLayout.SOUTH)
        })
        add(JPanel(BorderLayout()).apply {
            border = IdeBorderFactory.createTitledBorder("Cells of the selected row")
            add(JBLabel("Merged cells: Col span joins columns to the right, Row span joins the rows below (skip those columns there).").apply {
                border = JBUI.Borders.emptyBottom(4)
            }, BorderLayout.NORTH)
            add(JBScrollPane(cellTable).apply { preferredSize = Dimension(JBUI.scale(760), JBUI.scale(150)) }, BorderLayout.CENTER)
            add(JPanel(FlowLayout(FlowLayout.LEFT)).apply {
                add(button("Add Cell") {
                    val row = rowTable.selectedRow.takeIf { it >= 0 } ?: return@button
                    cells(row).add(linkedMapOf<String, Any?>("text" to ""))
                    cellModel.fireTableDataChanged()
                })
                add(button("Remove Cell") {
                    val row = rowTable.selectedRow.takeIf { it >= 0 } ?: return@button
                    cellTable.selectedRow.takeIf { it >= 0 }?.let { cells(row).removeAt(it); cellModel.fireTableDataChanged() }
                })
                add(button("Text Expression…") {
                    val row = rowTable.selectedRow.takeIf { it >= 0 } ?: return@button
                    val index = cellTable.selectedRow.takeIf { it >= 0 } ?: return@button
                    val cell = cells(row).getOrNull(index).mutableObj() ?: return@button
                    openExpression(cell.text("text") ?: "")?.let { cell["text"] = it; cellModel.fireTableRowsUpdated(index, index) }
                })
            }, BorderLayout.SOUTH)
        })
    }

    override fun doOKAction() {
        stop()
        super.doOKAction()
    }
}
