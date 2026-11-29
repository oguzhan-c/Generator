// ReportBandsDialog.kt: Edit and Reorder Bands (DevExpress'teki gibi): sabit bantları aç / kapat, grupları ve detay raporlarını sırala.
package com.canfx.canfxgen.report

import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.ui.IdeBorderFactory
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.GridLayout
import javax.swing.BoxLayout
import javax.swing.DefaultListModel
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.ListSelectionModel

/**
 * Bantlar diyaloğu: solda sabit bantlar (onay kutusu), sağda gruplar (dıştan içe) ve detay raporları; yukarı / aşağı taşınır,
 * silinir. Değişiklikler kopyada yapılır; OK ile [apply] rapora yazar (grup sırası basılış düzenini değiştirir).
 */
internal class ReportBandsDialog(project: Project, private val model: ReportModel) : DialogWrapper(project) {
    private val fixed = listOf(
        "reportHeader" to "Report Header", "pageHeader" to "Page Header", "detail" to "Detail",
        "reportFooter" to "Report Footer", "pageFooter" to "Page Footer", "noData" to "No Data",
    )
    private val checks = fixed.map { (slot, label) -> slot to JBCheckBox(label, model.root[slot] != null) }

    private data class Entry(val label: String, val value: Any?) {
        override fun toString() = label
    }

    private val groups = DefaultListModel<Entry>().apply {
        model.root["groups"].mutableArr().orEmpty().forEach { g -> addElement(Entry("Group: ${g.mutableObj()?.text("expression") ?: "?"}", g)) }
    }
    private val details = DefaultListModel<Entry>().apply {
        model.existingDetails.forEachIndexed { i, d -> addElement(Entry(model.detailName(i), d)) }
    }

    init {
        title = "Edit and Reorder Bands"
        init()
    }

    private fun ordered(list: DefaultListModel<Entry>): JComponent {
        val view = JBList(list).apply { selectionMode = ListSelectionModel.SINGLE_SELECTION }
        fun move(delta: Int) {
            val i = view.selectedIndex
            val j = i + delta
            if (i < 0 || j !in 0 until list.size()) return
            val entry = list.remove(i)
            list.add(j, entry)
            view.selectedIndex = j
        }
        return JPanel(BorderLayout(JBUI.scale(4), 0)).apply {
            add(JBScrollPane(view).apply { preferredSize = Dimension(JBUI.scale(280), JBUI.scale(120)) }, BorderLayout.CENTER)
            add(JPanel(GridLayout(0, 1, 0, JBUI.scale(4))).apply {
                add(JButton("Move Up").apply { addActionListener { move(-1) } })
                add(JButton("Move Down").apply { addActionListener { move(1) } })
                add(JButton("Remove").apply { addActionListener { view.selectedIndex.takeIf { it >= 0 }?.let(list::remove) } })
            }, BorderLayout.EAST)
        }
    }

    override fun createCenterPanel(): JComponent = JPanel(BorderLayout(JBUI.scale(12), 0)).apply {
        add(JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            border = IdeBorderFactory.createTitledBorder("Bands")
            checks.forEach { add(it.second) }
        }, BorderLayout.WEST)
        add(JPanel(GridLayout(2, 1, 0, JBUI.scale(8))).apply {
            add(ordered(groups).apply { border = IdeBorderFactory.createTitledBorder("Groups (outer first)") })
            add(ordered(details).apply { border = IdeBorderFactory.createTitledBorder("Detail Reports") })
        }, BorderLayout.CENTER)
    }

    /** Seçimleri rapora yazar: bant aç / kapat, grup ve detay raporu sırası (silinenler çıkar). */
    fun apply() {
        checks.forEach { (slot, box) ->
            if (box.isSelected && model.root[slot] == null) model.addBand(slot)
            if (!box.isSelected && model.root[slot] != null) model.removeBand(slot)
        }
        val groupList = model.groups
        val newGroups = (0 until groups.size()).map { groups[it].value }
        groupList.clear()
        groupList.addAll(newGroups)
        if (groupList.isEmpty()) model.root.remove("groups")
        val newDetails = (0 until details.size()).map { details[it].value }
        if (newDetails.isEmpty()) {
            model.root.remove("detailReports")
        } else {
            model.detailReports.clear()
            model.detailReports.addAll(newDetails)
        }
    }
}
