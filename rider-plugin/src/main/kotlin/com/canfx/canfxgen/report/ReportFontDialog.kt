// ReportFontDialog.kt: Google Fonts yazı tipi seçici: katalog canfxgen'den, arama ve kategori; seçilen aile arka planda iner.
package com.canfx.canfxgen.report

import com.canfx.canfxgen.CanGenResult
import com.canfx.canfxgen.CanGenRunner
import com.canfx.canfxgen.arr
import com.canfx.canfxgen.bool
import com.canfx.canfxgen.obj
import com.canfx.canfxgen.str
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.Messages
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.DocumentAdapter
import com.intellij.ui.SearchTextField
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.DefaultListModel
import javax.swing.JComponent
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.ListSelectionModel
import javax.swing.event.DocumentEvent

/** Katalogdaki aile. */
internal data class FontFamily(val family: String, val category: String, val installed: Boolean)

/**
 * Yazı tipi seçici (DevExpress'teki font listesi yerine Google Fonts): bütün aileler popülerlik sırasıyla, arama kutusu ve
 * kategori süzgeci; indirilmiş aileler ✓ ile. [result] seçilen aile. Seçilen aile indirilmemişse [install] arka planda indirir
 * (önizleme ve uygulama aynı önbelleği kullanır; uygulamada rapor kaydedilince ya da basılırken de iner).
 */
internal class ReportFontDialog(project: Project, private val families: List<FontFamily>, current: String) : DialogWrapper(project) {
    private val search = SearchTextField(false).apply { text = "" }
    private val categories = ComboBox(arrayOf("All categories") + families.map { it.category }.distinct().sorted().toTypedArray())
    private val listModel = DefaultListModel<FontFamily>()
    private val list = JBList(listModel).apply {
        selectionMode = ListSelectionModel.SINGLE_SELECTION
        cellRenderer = object : ColoredListCellRenderer<FontFamily>() {
            override fun customizeCellRenderer(list: JList<out FontFamily>, value: FontFamily?, index: Int, selected: Boolean, hasFocus: Boolean) {
                value ?: return
                append(value.family)
                append("  " + value.category.lowercase().replace('_', ' '), SimpleTextAttributes.GRAYED_ATTRIBUTES)
                if (value.installed) append("  ✓ downloaded", SimpleTextAttributes.GRAY_SMALL_ATTRIBUTES)
            }
        }
        addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (e.clickCount == 2 && selectedValue != null) doOKAction()
            }
        })
    }

    val result: String? get() = list.selectedValue?.family

    init {
        title = "Choose Font (Google Fonts)"
        search.addDocumentListener(object : DocumentAdapter() {
            override fun textChanged(e: DocumentEvent) = fill()
        })
        categories.addActionListener { fill() }
        fill()
        families.indexOfFirst { it.family.equals(current, ignoreCase = true) }.takeIf { it >= 0 }?.let { index ->
            list.setSelectedValue(families[index], true)
        }
        init()
    }

    private fun fill() {
        val needle = search.text.trim()
        val category = categories.selectedItem?.toString()?.takeIf { it != "All categories" }
        val selected = list.selectedValue
        listModel.clear()
        families.asSequence()
            .filter { needle.isEmpty() || it.family.contains(needle, ignoreCase = true) }
            .filter { category == null || it.category == category }
            .forEach(listModel::addElement)
        if (selected != null) list.setSelectedValue(selected, true)
    }

    override fun getPreferredFocusedComponent(): JComponent = search.textEditor

    override fun createCenterPanel(): JComponent = JPanel(BorderLayout(0, JBUI.scale(6))).apply {
        add(JPanel(BorderLayout(JBUI.scale(6), 0)).apply {
            add(search, BorderLayout.CENTER)
            add(categories, BorderLayout.EAST)
        }, BorderLayout.NORTH)
        add(JBScrollPane(list).apply { preferredSize = Dimension(JBUI.scale(420), JBUI.scale(360)) }, BorderLayout.CENTER)
    }

    companion object {
        /** Katalog (ilerleme penceresiyle); alınamazsa hata gösterilir, <c>null</c>. */
        fun load(project: Project, directory: String): List<FontFamily>? {
            val result = ProgressManager.getInstance().runProcessWithProgressSynchronously<CanGenResult, RuntimeException>(
                { CanGenRunner.run(directory, "report", "fonts") }, "Loading Google Fonts", true, project,
            )
            if (!result.ok) {
                Messages.showErrorDialog(project, result.error ?: "The Google Fonts catalog could not be loaded.", "Choose Font")
                return null
            }
            return result.json["families"].arr().map { it.obj() }.map { FontFamily(it.str("family") ?: "", it.str("category") ?: "", it.bool("installed")) }
                .filter { it.family.isNotEmpty() }
        }

        /** Aileyi arka planda indirir; bitince [done] (başarılı mı, hata metni). */
        fun install(directory: String, family: String, done: (Boolean, String?) -> Unit) {
            ApplicationManager.getApplication().executeOnPooledThread {
                val result = CanGenRunner.run(directory, "report", "fonts", "--install", family)
                ApplicationManager.getApplication().invokeLater { done(result.ok, result.error) }
            }
        }
    }
}
