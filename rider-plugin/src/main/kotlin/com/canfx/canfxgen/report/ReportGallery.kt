// ReportGallery.kt: rapor galerisi (DevExpress'teki Report Gallery): öğe grupları, bantlar ve rapor şablonları kullanıcı klasöründe.
package com.canfx.canfxgen.report

import com.canfx.canfxgen.Json
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.Messages
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.Dimension
import java.io.File
import javax.swing.DefaultListModel
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.ListSelectionModel

/**
 * Galeri girdisi: [kind] `items` (öğe listesi), `band` (bant nesnesi) ya da `report` (bütün rapor: şablon). Dosya
 * `~/.canfx/report-gallery.json`; bütün projelerde ortak.
 */
internal data class GalleryEntry(val name: String, val kind: String, val value: Any?) {
    override fun toString() = "$name  (${kind})"
}

internal object ReportGallery {
    private val file: File get() = File(System.getProperty("user.home"), ".canfx/report-gallery.json")

    fun load(): MutableList<GalleryEntry> {
        val root = runCatching { Json.parse(file.readText()) }.getOrNull().mutableArr() ?: return mutableListOf()
        return root.mapNotNull { it.mutableObj() }.mapNotNull { e ->
            val name = e.text("name") ?: return@mapNotNull null
            GalleryEntry(name, e.text("kind") ?: "items", e["value"])
        }.toMutableList()
    }

    fun save(entries: List<GalleryEntry>) {
        file.parentFile.mkdirs()
        file.writeText(ReportJson.write(ArrayList<Any?>(entries.map { linkedMapOf<String, Any?>("name" to it.name, "kind" to it.kind, "value" to it.value) })))
    }

    /** Yeni girdi (aynı ad ve türde olan değiştirilir). */
    fun add(entry: GalleryEntry) {
        val entries = load()
        entries.removeIf { it.name.equals(entry.name, ignoreCase = true) && it.kind == entry.kind }
        entries.add(entry.copy(value = ReportModel.deepCopy(entry.value)))
        save(entries)
    }
}

/** Galeriden seçim: türe göre süzülmüş liste; silme ve yeniden adlandırma. */
internal class ReportGalleryDialog(private val project: Project, private val kinds: Set<String>, title: String) : DialogWrapper(project) {
    private val entries = ReportGallery.load()
    private val entryModel = DefaultListModel<GalleryEntry>().apply { entries.filter { it.kind in kinds }.forEach(::addElement) }
    private val list = JBList(entryModel).apply { selectionMode = ListSelectionModel.SINGLE_SELECTION }

    val selected: GalleryEntry? get() = list.selectedValue

    init {
        this.title = title
        init()
        if (!entryModel.isEmpty) list.selectedIndex = 0
    }

    override fun createCenterPanel(): JComponent = JPanel(BorderLayout(JBUI.scale(6), 0)).apply {
        add(JBScrollPane(list).apply { preferredSize = Dimension(JBUI.scale(420), JBUI.scale(260)) }, BorderLayout.CENTER)
        add(JPanel(java.awt.GridLayout(0, 1, 0, JBUI.scale(4))).apply {
            add(JButton("Rename…").apply {
                addActionListener {
                    val entry = list.selectedValue ?: return@addActionListener
                    val name = Messages.showInputDialog(project, "Name:", "Rename", null, entry.name, null)?.trim()?.takeIf { it.isNotEmpty() } ?: return@addActionListener
                    val renamed = entry.copy(name = name)
                    entries[entries.indexOf(entry)] = renamed
                    entryModel.set(list.selectedIndex, renamed)
                    ReportGallery.save(entries)
                }
            })
            add(JButton("Delete").apply {
                addActionListener {
                    val entry = list.selectedValue ?: return@addActionListener
                    entries.remove(entry)
                    entryModel.removeElement(entry)
                    ReportGallery.save(entries)
                }
            })
        }, BorderLayout.EAST)
    }
}
