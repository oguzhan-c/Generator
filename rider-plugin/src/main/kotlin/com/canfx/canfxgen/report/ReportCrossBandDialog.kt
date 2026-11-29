// ReportCrossBandDialog.kt: çapraz bant öğeleri (DevExpress'teki XRCrossBandLine / XRCrossBandBox) tablosu.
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
 * Çapraz bant öğeleri: tür (çizgi / kutu), başlangıç ve bitiş bandı, X ve genişlik (mm), bantlara göre üst / alt uzaklık,
 * renk, kalınlık (pt), çizgi stili. Kopyada düzenlenir; OK ile [result] (boşsa alan silinir).
 */
internal class ReportCrossBandDialog(project: Project, model: ReportModel) : DialogWrapper(project) {
    private val rows: MutableList<MutableMap<String, Any?>> =
        model.root["crossBandItems"].mutableArr().orEmpty().mapNotNull { ReportModel.deepCopy(it).mutableObj() }.toMutableList()

    /** Raporun kendi bantları (detay raporlarınınkiler değil), çapraz bant adıyla. */
    private val bandNames = model.bands().filter { !it.slot.startsWith("detailReports") }.map { ReportCanvas.crossBandName(it.slot) }

    val result: List<MutableMap<String, Any?>> get() = rows

    private class Column(val title: String, val key: String, val number: Boolean, val default: Any?)

    private val columns = listOf(
        Column("Kind", "kind", false, "Line"),
        Column("Start band", "startBand", false, "ReportHeader"),
        Column("End band", "endBand", false, "ReportFooter"),
        Column("X (mm)", "x", true, 0.0),
        Column("Width (mm, box)", "width", true, 20.0),
        Column("Start offset (mm)", "startOffset", true, 0.0),
        Column("End offset (mm, empty: band bottom)", "endOffset", true, null),
        Column("Color", "color", false, "#000000"),
        Column("Thickness (pt)", "thickness", true, 0.5),
        Column("Style", "dash", false, "Solid"),
    )

    private val tableModel = object : AbstractTableModel() {
        override fun getRowCount() = rows.size
        override fun getColumnCount() = columns.size
        override fun getColumnName(column: Int) = columns[column].title
        override fun isCellEditable(row: Int, column: Int) = true
        override fun getValueAt(row: Int, column: Int): Any? {
            val value = rows[row][columns[column].key] ?: columns[column].default ?: return ""
            return if (value is Number) ReportJson.number(value.toDouble()) else value.toString()
        }

        override fun setValueAt(value: Any?, row: Int, column: Int) {
            val c = columns[column]
            val text = value?.toString()?.trim().orEmpty()
            val converted: Any? = if (c.number) text.replace(',', '.').toDoubleOrNull() else text.ifEmpty { null }
            if (converted == null || converted == c.default) rows[row].remove(c.key) else rows[row][c.key] = converted
            fireTableRowsUpdated(row, row)
        }
    }

    private val table = JBTable(tableModel).apply {
        fun choices(column: Int, options: List<String>) {
            columnModel.getColumn(column).cellEditor = DefaultCellEditor(ComboBox(options.toTypedArray()))
        }
        choices(0, listOf("Line", "Box"))
        choices(1, bandNames)
        choices(2, bandNames)
        choices(9, listOf("Solid", "Dash", "Dot", "DashDot"))
    }

    init {
        title = "Cross-Band Items"
        init()
    }

    override fun createCenterPanel(): JComponent = JPanel(BorderLayout()).apply {
        add(JBScrollPane(table).apply { preferredSize = Dimension(JBUI.scale(900), JBUI.scale(220)) }, BorderLayout.CENTER)
        add(JPanel(FlowLayout(FlowLayout.LEFT)).apply {
            add(JButton("Add Line").apply { addActionListener { add("Line") } })
            add(JButton("Add Box").apply { addActionListener { add("Box") } })
            add(JButton("Remove").apply {
                addActionListener {
                    val row = table.selectedRow
                    if (row >= 0) {
                        table.cellEditor?.stopCellEditing()
                        rows.removeAt(row)
                        tableModel.fireTableDataChanged()
                    }
                }
            })
        }, BorderLayout.SOUTH)
    }

    private fun add(kind: String) {
        table.cellEditor?.stopCellEditing()
        rows.add(linkedMapOf<String, Any?>(
            "kind" to kind,
            "startBand" to (bandNames.firstOrNull() ?: "ReportHeader"),
            "endBand" to (bandNames.lastOrNull { it != "PageFooter" && it != "NoData" } ?: "ReportFooter"),
        ).apply { if (kind == "Line") remove("kind") })
        tableModel.fireTableDataChanged()
    }

    override fun doOKAction() {
        table.cellEditor?.stopCellEditing()
        super.doOKAction()
    }
}
