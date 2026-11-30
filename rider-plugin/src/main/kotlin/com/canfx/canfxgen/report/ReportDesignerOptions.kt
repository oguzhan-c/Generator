// ReportDesignerOptions.kt: tasarımcı seçenekleri (ızgara, yapışma) ve grafik serisi düzenleyicisi.
package com.canfx.canfxgen.report

import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.table.JBTable
import com.intellij.util.ui.FormBuilder
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.FlowLayout
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.JSpinner
import javax.swing.SpinnerNumberModel
import javax.swing.table.AbstractTableModel

/**
 * Tasarımcı seçenekleri (IDE genelinde saklanır): ızgara görünür mü ve aralığı, taşırken / boyutlandırırken yapışma ve adımı
 * (mm). Alt tuşu yapışmayı her zaman kapatır (0,1 mm).
 */
internal data class DesignerOptions(val showGrid: Boolean, val gridStep: Double, val snap: Boolean, val snapStep: Double) {
    fun save() {
        val p = PropertiesComponent.getInstance()
        p.setValue(KEY_SHOW_GRID, showGrid, true)
        p.setValue(KEY_GRID_STEP, gridStep.toString())
        p.setValue(KEY_SNAP, snap, true)
        p.setValue(KEY_SNAP_STEP, snapStep.toString())
    }

    companion object {
        private const val KEY_SHOW_GRID = "canfx.report.designer.showGrid"
        private const val KEY_GRID_STEP = "canfx.report.designer.gridStep"
        private const val KEY_SNAP = "canfx.report.designer.snap"
        private const val KEY_SNAP_STEP = "canfx.report.designer.snapStep"

        fun load(): DesignerOptions {
            val p = PropertiesComponent.getInstance()
            return DesignerOptions(
                showGrid = p.getBoolean(KEY_SHOW_GRID, true),
                gridStep = p.getValue(KEY_GRID_STEP)?.toDoubleOrNull()?.coerceIn(1.0, 50.0) ?: 5.0,
                snap = p.getBoolean(KEY_SNAP, true),
                snapStep = p.getValue(KEY_SNAP_STEP)?.toDoubleOrNull()?.coerceIn(0.1, 50.0) ?: 1.0,
            )
        }
    }
}

internal class DesignerOptionsDialog(project: Project, current: DesignerOptions) : DialogWrapper(project) {
    private val showGrid = JBCheckBox("Show grid", current.showGrid)
    private val gridStep = JSpinner(SpinnerNumberModel(current.gridStep, 1.0, 50.0, 1.0))
    private val snap = JBCheckBox("Snap to grid when moving and resizing (Alt: off)", current.snap)
    private val snapStep = JSpinner(SpinnerNumberModel(current.snapStep, 0.1, 50.0, 0.5))

    val result: DesignerOptions
        get() = DesignerOptions(showGrid.isSelected, (gridStep.value as Number).toDouble(), snap.isSelected, (snapStep.value as Number).toDouble())

    init {
        title = "Designer Options"
        init()
    }

    override fun createCenterPanel(): JComponent = FormBuilder.createFormBuilder()
        .addComponent(showGrid)
        .addLabeledComponent("Grid spacing (mm):", gridStep)
        .addComponent(snap)
        .addLabeledComponent("Snap step (mm):", snapStep)
        .panel
}

/**
 * Grafik serileri (DevExpress'teki Series Collection Editor): her satır bir seri; değer (toplama ifadesi), gösterge adı, renk,
 * kabarcık grafiğinde büyüklük.
 * Kopyada düzenlenir, sıralanır; OK ile [result].
 */
internal class ChartSeriesDialog(project: Project, series: List<Any?>, private val openExpression: (String) -> String?) : DialogWrapper(project) {
    private val rows: MutableList<MutableMap<String, Any?>> = series.mapNotNull { ReportModel.deepCopy(it).mutableObj() }.toMutableList()

    val result: List<MutableMap<String, Any?>> get() = rows.filter { !it.text("value").isNullOrBlank() }

    private val keys = listOf(
        "value" to "Value (Sum([amount]), Count() …)", "caption" to "Caption", "color" to "Color (#RRGGBB)", "weight" to "Bubble size (aggregate)",
        "filter" to "Filter (row expression)", "secondaryAxis" to "Secondary axis (true / false)",
        "pane" to "Pane (0 main, 1, 2 …)", "marker" to "Marker (Default, None, Circle, Square, Diamond, Triangle)", "markerSize" to "Marker size (pt)",
        "lineStyle" to "Line style (Solid, Dash, Dot, DashDot)", "lineWidth" to "Line width (pt)",
    )

    /** Sayı olarak yazılan sütunlar (panel tam sayı). */
    private val numbers = setOf("pane", "markerSize", "lineWidth")

    private val tableModel = object : AbstractTableModel() {
        override fun getRowCount() = rows.size
        override fun getColumnCount() = keys.size
        override fun getColumnName(column: Int) = keys[column].second
        override fun isCellEditable(row: Int, column: Int) = true
        override fun getValueAt(row: Int, column: Int): Any = rows[row][keys[column].first]?.let { if (it is Number) ReportJson.number(it.toDouble()) else it.toString() } ?: ""
        override fun setValueAt(value: Any?, row: Int, column: Int) {
            val text = value?.toString()?.trim().orEmpty()
            val key = keys[column].first
            when {
                text.isEmpty() || (key == "secondaryAxis" && !text.toBoolean()) -> rows[row].remove(key)
                key == "secondaryAxis" -> rows[row][key] = true
                key == "pane" -> {
                    val pane = text.toIntOrNull()
                    if (pane == 0) rows[row].remove(key) else if (pane != null) rows[row][key] = pane
                }
                key in numbers -> text.replace(',', '.').toDoubleOrNull()?.let { rows[row][key] = it }
                else -> rows[row][key] = text
            }
            fireTableRowsUpdated(row, row)
        }
    }

    private val table = JBTable(tableModel)

    init {
        title = "Chart Series"
        init()
    }

    private fun move(delta: Int) {
        table.cellEditor?.stopCellEditing()
        val i = table.selectedRow
        val j = i + delta
        if (i < 0 || j !in rows.indices) return
        rows.add(j, rows.removeAt(i))
        tableModel.fireTableDataChanged()
        table.setRowSelectionInterval(j, j)
    }

    override fun createCenterPanel(): JComponent = JPanel(BorderLayout()).apply {
        add(JBLabel("One row per series; the value is an aggregate over the rows of each category.").apply { border = JBUI.Borders.emptyBottom(6) }, BorderLayout.NORTH)
        add(JBScrollPane(table).apply { preferredSize = Dimension(JBUI.scale(900), JBUI.scale(200)) }, BorderLayout.CENTER)
        add(JPanel(FlowLayout(FlowLayout.LEFT)).apply {
            add(JButton("Add").apply {
                addActionListener {
                    table.cellEditor?.stopCellEditing()
                    rows.add(linkedMapOf<String, Any?>("value" to "Count()"))
                    tableModel.fireTableDataChanged()
                }
            })
            add(JButton("Remove").apply {
                addActionListener {
                    table.cellEditor?.stopCellEditing()
                    table.selectedRow.takeIf { it >= 0 }?.let { rows.removeAt(it); tableModel.fireTableDataChanged() }
                }
            })
            add(JButton("Move Up").apply { addActionListener { move(-1) } })
            add(JButton("Move Down").apply { addActionListener { move(1) } })
            add(JButton("Value Expression…").apply {
                addActionListener {
                    val row = table.selectedRow.takeIf { it >= 0 } ?: return@addActionListener
                    table.cellEditor?.stopCellEditing()
                    openExpression(rows[row].text("value") ?: "")?.let { rows[row]["value"] = it; tableModel.fireTableRowsUpdated(row, row) }
                }
            })
        }, BorderLayout.SOUTH)
    }

    override fun doOKAction() {
        table.cellEditor?.stopCellEditing()
        super.doOKAction()
    }
}
