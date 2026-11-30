// ReportPanels.kt: Tasarımcının yan panelleri: araç kutusu simgeleri, Field List, Report Explorer, Group and Sort, biçimlendirme çubuğu.
package com.canfx.canfxgen.report

import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.Messages
import com.intellij.ui.ColoredTreeCellRenderer
import com.intellij.ui.JBColor
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.table.JBTable
import com.intellij.ui.treeStructure.Tree
import com.intellij.util.ui.JBUI
import java.awt.BasicStroke
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Component
import java.awt.FlowLayout
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.datatransfer.StringSelection
import java.awt.datatransfer.Transferable
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.Icon
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JMenuItem
import javax.swing.JPanel
import javax.swing.JPopupMenu
import javax.swing.JToggleButton
import javax.swing.JTree
import javax.swing.TransferHandler
import javax.swing.table.AbstractTableModel
import javax.swing.tree.DefaultMutableTreeNode
import javax.swing.tree.DefaultTreeModel
import javax.swing.tree.TreePath

// ====================================================================== simgeler

/** Araç kutusu ve menüler için çizilmiş küçük simgeler (platform simge adlarına bağımlı değil). */
internal class ToolIcon(private val kind: String) : Icon {
    override fun getIconWidth() = JBUI.scale(16)
    override fun getIconHeight() = JBUI.scale(16)

    override fun paintIcon(c: Component?, g: Graphics, x: Int, y: Int) {
        val g2 = g.create() as Graphics2D
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g2.translate(x, y)
        val s = JBUI.scale(16).toFloat() / 16f
        g2.scale(s.toDouble(), s.toDouble())
        val ink = JBColor(Color(0x4B5563), Color(0xC9CDD3))
        val accent = JBColor(Color(0x2F7BEE), Color(0x4A8FF5))
        g2.stroke = BasicStroke(1.3f)
        when (kind) {
            "text", "label" -> { g2.color = ink; g2.font = Font(Font.SANS_SERIF, Font.BOLD, 12); g2.drawString("A", 3, 13) }
            "line" -> { g2.color = ink; g2.drawLine(2, 13, 14, 3) }
            "rectangle" -> { g2.color = ink; g2.drawRect(2, 4, 12, 9) }
            "table" -> { g2.color = accent; g2.drawRect(1, 2, 14, 12); g2.drawLine(1, 6, 15, 6); g2.drawLine(1, 10, 15, 10); g2.drawLine(6, 2, 6, 14) }
            "matrix" -> { g2.color = accent; g2.drawRect(1, 2, 14, 12); g2.fillRect(1, 2, 14, 4); g2.fillRect(1, 2, 4, 12) }
            "subreport" -> { g2.color = ink; g2.drawRect(1, 1, 10, 12); g2.color = accent; g2.drawRect(5, 5, 10, 10) }
            "image" -> { g2.color = ink; g2.drawRect(1, 2, 14, 12); g2.color = accent; g2.fillOval(4, 5, 3, 3); g2.drawLine(2, 13, 7, 8); g2.drawLine(7, 8, 10, 11); g2.drawLine(10, 11, 14, 6) }
            "chart" -> { g2.color = accent; g2.fillRect(2, 9, 3, 5); g2.fillRect(7, 4, 3, 10); g2.fillRect(12, 7, 3, 7); g2.color = ink; g2.drawLine(1, 14, 15, 14) }
            "checkbox" -> { g2.color = ink; g2.drawRect(2, 3, 10, 10); g2.color = accent; g2.drawLine(4, 8, 7, 11); g2.drawLine(7, 11, 11, 5) }
            "pageinfo" -> { g2.color = ink; g2.drawRect(3, 1, 10, 14); g2.font = Font(Font.SANS_SERIF, Font.BOLD, 8); g2.drawString("#", 6, 12) }
            "pagebreak" -> { g2.color = JBColor(Color(0xD14343), Color(0xE06C6C)); g2.drawLine(1, 8, 4, 8); g2.drawLine(6, 8, 10, 8); g2.drawLine(12, 8, 15, 8); g2.color = ink; g2.drawRect(4, 1, 8, 5); g2.drawRect(4, 10, 8, 5) }
            "barcode" -> { g2.color = ink; listOf(2, 4, 5, 8, 10, 11, 13).forEach { g2.drawLine(it, 3, it, 13) } }
            "panel" -> { g2.color = ink; g2.drawRect(1, 2, 14, 12); g2.color = accent; g2.drawRect(3, 4, 5, 3); g2.drawRect(3, 9, 9, 3) }
            "sparkline" -> { g2.color = accent; g2.drawLine(1, 11, 4, 7); g2.drawLine(4, 7, 7, 10); g2.drawLine(7, 10, 10, 4); g2.drawLine(10, 4, 15, 6) }
            "gauge" -> { g2.color = ink; g2.drawArc(2, 4, 12, 12, 0, 180); g2.color = accent; g2.drawLine(8, 10, 12, 5) }
            "style" -> { g2.color = JBColor(Color(0xEC4899), Color(0xF472B6)); g2.fillOval(3, 3, 10, 10) }
            "field" -> { g2.color = JBColor(Color(0xE5B23A), Color(0xE5B23A)); g2.fillRect(3, 3, 10, 10) }
            "number" -> { g2.color = accent; g2.font = Font(Font.SANS_SERIF, Font.BOLD, 10); g2.drawString("#", 4, 12) }
            "date" -> { g2.color = accent; g2.drawRect(2, 3, 12, 11); g2.drawLine(2, 6, 14, 6) }
            "boolean" -> { g2.color = accent; g2.drawRect(2, 2, 12, 12); g2.drawLine(4, 8, 7, 11); g2.drawLine(7, 11, 12, 4) }
            "string" -> { g2.color = ink; g2.font = Font(Font.SANS_SERIF, Font.PLAIN, 10); g2.drawString("ab", 2, 12) }
            "source" -> { g2.color = accent; g2.drawOval(3, 1, 10, 4); g2.drawLine(3, 3, 3, 13); g2.drawLine(13, 3, 13, 13); g2.drawArc(3, 11, 10, 4, 180, 180) }
            "parameter" -> { g2.color = JBColor(Color(0x8B5CF6), Color(0x8B5CF6)); g2.font = Font(Font.SANS_SERIF, Font.BOLD, 12); g2.drawString("?", 5, 13) }
            "calculated" -> { g2.color = JBColor(Color(0x10B981), Color(0x10B981)); g2.font = Font(Font.SERIF, Font.ITALIC, 12); g2.drawString("fx", 2, 12) }
            "band" -> { g2.color = ink; g2.drawRect(1, 4, 14, 8); g2.drawLine(1, 7, 15, 7) }
            "report" -> { g2.color = ink; g2.drawRect(3, 1, 10, 14); g2.drawLine(5, 5, 11, 5); g2.drawLine(5, 8, 11, 8); g2.drawLine(5, 11, 9, 11) }
            "rule" -> { g2.color = JBColor(Color(0xF59E0B), Color(0xF59E0B)); g2.drawLine(3, 13, 8, 3); g2.drawLine(8, 3, 13, 13); g2.drawLine(5, 9, 11, 9) }
            "shape" -> { g2.color = ink; g2.drawOval(2, 3, 12, 10) }
            "richtext" -> { g2.color = ink; g2.font = Font(Font.SERIF, Font.BOLD, 11); g2.drawString("R", 2, 12); g2.color = accent; g2.font = Font(Font.SERIF, Font.ITALIC, 9); g2.drawString("t", 10, 13) }
            "comb" -> { g2.color = ink; g2.drawRect(1, 5, 14, 6); g2.drawLine(5, 5, 5, 11); g2.drawLine(8, 5, 8, 11); g2.drawLine(11, 5, 11, 11) }
            "pdf" -> { g2.color = ink; g2.drawRect(3, 1, 10, 14); g2.color = JBColor(Color(0xD14343), Color(0xE06C6C)); g2.font = Font(Font.SANS_SERIF, Font.BOLD, 6); g2.drawString("PDF", 3, 11) }
            "toc" -> { g2.color = ink; g2.drawLine(2, 4, 14, 4); g2.drawLine(4, 8, 14, 8); g2.drawLine(4, 12, 14, 12); g2.color = accent; g2.fillRect(2, 7, 1, 2); g2.fillRect(2, 11, 1, 2) }
            "crossband" -> { g2.color = accent; g2.drawLine(4, 1, 4, 15); g2.drawLine(12, 1, 12, 15); g2.color = ink; g2.drawLine(1, 5, 15, 5); g2.drawLine(1, 11, 15, 11) }
            else -> { g2.color = ink; g2.drawRect(3, 3, 10, 10) }
        }
        g2.dispose()
    }
}

/**
 * Araç kutusu (DevExpress'teki gibi): arama kutusu ve gruplar (başlık satırı); çift tık ya da yüzeye sürükleme öğe ekler.
 */
internal class ToolboxPanel(private val onAdd: (String) -> Unit) : JPanel(BorderLayout()) {
    private val search = com.intellij.ui.SearchTextField(false)
    private val entries = javax.swing.DefaultListModel<Any>()
    private val list = com.intellij.ui.components.JBList(entries)

    init {
        search.addDocumentListener(object : com.intellij.ui.DocumentAdapter() {
            override fun textChanged(e: javax.swing.event.DocumentEvent) = fill()
        })
        list.cellRenderer = object : com.intellij.ui.ColoredListCellRenderer<Any>() {
            override fun customizeCellRenderer(list: javax.swing.JList<out Any>, value: Any?, index: Int, selected: Boolean, hasFocus: Boolean) {
                when (value) {
                    is String -> append(value, SimpleTextAttributes.GRAYED_BOLD_ATTRIBUTES)
                    is Pair<*, *> -> {
                        icon = ToolIcon(value.first as String)
                        append(value.second as String)
                    }
                }
            }
        }
        list.dragEnabled = true
        list.transferHandler = ExportHandler { tool()?.let { "tool:$it" } }
        list.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (e.clickCount == 2) tool()?.let(onAdd)
            }
        })
        add(search, BorderLayout.NORTH)
        add(JBScrollPane(list), BorderLayout.CENTER)
        fill()
    }

    /** Seçili aracın türü (grup başlığı seçiliyse boş). */
    private fun tool(): String? = (list.selectedValue as? Pair<*, *>)?.first as? String

    private fun fill() {
        val needle = search.text.trim()
        entries.clear()
        for ((group, tools) in ReportCanvas.TOOL_GROUPS) {
            val matching = tools.filter { needle.isEmpty() || it.second.contains(needle, ignoreCase = true) || it.first.contains(needle, ignoreCase = true) }
            if (matching.isEmpty()) continue
            entries.addElement(group)
            matching.forEach { entries.addElement(it) }
        }
    }
}

/** Sürükle-bırak: listeden / ağaçtan dizgi (`field:ad`, `tool:text`). */
internal class ExportHandler(private val value: () -> String?) : TransferHandler() {
    override fun getSourceActions(c: JComponent): Int = COPY
    override fun createTransferable(c: JComponent): Transferable? = value()?.let(::StringSelection)
}

// ====================================================================== Field List

/** Ağaç düğümünün verisi. */
internal data class TreeEntry(val text: String, val detail: String?, val icon: String, val drag: String? = null, val target: Any? = null, val slot: String? = null)

/**
 * Field List: veri kaynağının alanları (sürükle: bağlı metin), hesaplanmış alanlar ve parametreler. Sağ tıkla
 * hesaplanmış alan ya da parametre eklenir (DevExpress'teki Add Calculated Field / Add Parameter).
 */
internal class FieldListPanel(private val project: Project, private val onAdd: (String) -> Unit, private val onChanged: (String) -> Unit) : JPanel(BorderLayout()) {
    private val root = DefaultMutableTreeNode()
    private val tree = Tree(DefaultTreeModel(root)).apply {
        isRootVisible = false
        showsRootHandles = true
        cellRenderer = EntryRenderer()
        dragEnabled = true
        transferHandler = ExportHandler { dragValue() }
    }
    private var model: ReportModel? = null
    private var source: SourceInfo? = null

    /** Arama: alan, hesaplanmış alan ve parametre adında / başlığında geçenler (büyük/küçük harf duyarsız). */
    private val search = com.intellij.ui.SearchTextField(false).apply {
        textEditor.emptyText.text = "Search fields"
        addDocumentListener(object : com.intellij.ui.DocumentAdapter() {
            override fun textChanged(e: javax.swing.event.DocumentEvent) = show(model, source)
        })
    }

    init {
        add(search, BorderLayout.NORTH)
        add(JBScrollPane(tree), BorderLayout.CENTER)
        tree.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (e.clickCount == 2) selectedEntry()?.drag?.let(onAdd)
            }

            override fun mousePressed(e: MouseEvent) = popup(e)
            override fun mouseReleased(e: MouseEvent) = popup(e)
        })
    }

    private fun selectedEntry(): TreeEntry? = (tree.lastSelectedPathComponent as? DefaultMutableTreeNode)?.userObject as? TreeEntry

    /** Sürüklenen değer: tek alan `field:ad`, birden çok alan `fields:ad|Başlık;ad2|Başlık2` (tablo olur). */
    private fun dragValue(): String? {
        val entries = tree.selectionPaths.orEmpty().mapNotNull { ((it.lastPathComponent as? DefaultMutableTreeNode)?.userObject as? TreeEntry) }
            .filter { it.drag?.startsWith("field:") == true }
        fun caption(entry: TreeEntry) = entry.detail?.takeIf { d -> d.isNotBlank() && !d.contains('[') } ?: entry.text
        if (entries.size > 1)
            return "fields:" + entries.joinToString(";") { "${it.drag!!.removePrefix("field:")}|${caption(it)}" }
        // Tek alan: başlığıyla (başlık bandına bırakılınca başlık metni olur)
        entries.singleOrNull()?.let { return "${it.drag}|${caption(it)}" }
        return selectedEntry()?.drag
    }

    fun show(model: ReportModel?, source: SourceInfo?) {
        this.model = model
        this.source = source
        val needle = search.text.trim()
        fun visible(vararg texts: String?) = needle.isEmpty() || texts.any { it?.contains(needle, ignoreCase = true) == true }
        root.removeAllChildren()
        val sourceNode = DefaultMutableTreeNode(TreeEntry(source?.caption ?: source?.name ?: model?.dataSource ?: "(no data source)", source?.name?.takeIf { it != source.caption }, "source"))
        source?.fields?.filter { visible(it.name, it.caption) }?.forEach { sourceNode.add(DefaultMutableTreeNode(TreeEntry(it.name, it.caption, it.type, "field:${it.name}"))) }
        root.add(sourceNode)

        val calculated = DefaultMutableTreeNode(TreeEntry("Calculated Fields", null, "calculated", target = "calculated"))
        model?.root?.get("calculatedFields").mutableArr()?.mapNotNull { it.mutableObj() }?.filter { visible(it.text("name"), it.text("expression")) }?.forEach {
            calculated.add(DefaultMutableTreeNode(TreeEntry(it.text("name") ?: "?", it.text("expression"), "calculated", "field:${it.text("name")}")))
        }
        root.add(calculated)

        val parameters = DefaultMutableTreeNode(TreeEntry("Parameters", null, "parameter", target = "parameters"))
        model?.root?.get("parameters").mutableArr()?.mapNotNull { it.mutableObj() }?.filter { visible(it.text("name"), it.text("caption")) }?.forEach {
            val name = it.text("name") ?: "?"
            val detail = (it.text("caption") ?: it.text("type")) + if (it.flag("range")) "  (range: ?${name}_Start, ?${name}_End)" else ""
            parameters.add(DefaultMutableTreeNode(TreeEntry(name, detail, "parameter", "param:$name")))
        }
        root.add(parameters)

        (tree.model as DefaultTreeModel).reload()
        for (i in 0 until tree.rowCount) tree.expandRow(i)
    }

    private fun popup(e: MouseEvent) {
        if (!e.isPopupTrigger) return
        val menu = JPopupMenu()
        menu.add(JMenuItem("Add Calculated Field...", ToolIcon("calculated")).apply { addActionListener { addCalculated() } })
        menu.add(JMenuItem("Add Parameter...", ToolIcon("parameter")).apply { addActionListener { addParameter() } })
        menu.show(tree, e.x, e.y)
    }

    private fun addCalculated() {
        val current = model ?: return
        val name = Messages.showInputDialog(project, "Name of the calculated field (letters, digits, underscore):", "Add Calculated Field", null)?.trim() ?: return
        if (name.isEmpty()) return
        val expression = Messages.showInputDialog(project, "Expression, e.g. [unitPrice] * [quantity]:", "Add Calculated Field", null)?.trim() ?: return
        val list = current.root["calculatedFields"].mutableArr() ?: arrayListOf<Any?>().also { current.root["calculatedFields"] = it }
        list.add(linkedMapOf<String, Any?>("name" to name, "expression" to expression))
        onChanged("Add calculated field")
    }

    private fun addParameter() {
        val current = model ?: return
        val name = Messages.showInputDialog(project, "Parameter name (used as ?name in expressions):", "Add Parameter", null)?.trim() ?: return
        if (name.isEmpty()) return
        val types = arrayOf("String", "Number", "Date", "Boolean", "Date range", "Number range")
        val choice = Messages.showEditableChooseDialog("Type of the parameter:", "Add Parameter", null, types, "String", null) ?: return
        val list = current.root["parameters"].mutableArr() ?: arrayListOf<Any?>().also { current.root["parameters"] = it }
        // Aralık: değer [başlangıç, bitiş]; ifadede ?ad_Start / ?ad_End. Tarih aralığı varsayılan olarak "bu ay".
        val range = choice.endsWith(" range")
        val parameter = linkedMapOf<String, Any?>("name" to name, "type" to choice.removeSuffix(" range"), "caption" to name, "allowNull" to true)
        if (range) {
            parameter["range"] = true
            if (choice == "Date range") parameter["defaultRange"] = "ThisMonth"
        }
        list.add(parameter)
        onChanged("Add parameter")
    }
}

/** Ağaç satırı: simge, ad, gri ayrıntı. */
internal class EntryRenderer : ColoredTreeCellRenderer() {
    override fun customizeCellRenderer(tree: JTree, value: Any?, selected: Boolean, expanded: Boolean, leaf: Boolean, row: Int, hasFocus: Boolean) {
        val entry = (value as? DefaultMutableTreeNode)?.userObject as? TreeEntry ?: return
        icon = ToolIcon(entry.icon)
        append(entry.text)
        entry.detail?.takeIf { it.isNotBlank() }?.let { append("  $it", SimpleTextAttributes.GRAYED_ATTRIBUTES) }
    }
}

// ====================================================================== Report Explorer

/**
 * Report Explorer: rapor → bantlar → öğeler (panelin içindekiler de), çapraz bant öğeleri, veri kaynağı ve süzgeç, parametreler,
 * hesaplanan alanlar, biçimlendirme kuralları, biçimler. Tıklanan öğe / bant yüzeyde seçilir; çift tık ilgili diyaloğu açar
 * ([onOpen]: `style`, `parameter`, `filter`, `bands`, `crossband`).
 */
internal class ReportExplorerPanel(
    private val onSelect: (String?, MutableMap<String, Any?>?) -> Unit,
    private val onOpen: (String) -> Unit,
) : JPanel(BorderLayout()) {
    private val root = DefaultMutableTreeNode(TreeEntry("Report", null, "report"))
    private val tree = Tree(DefaultTreeModel(root)).apply {
        cellRenderer = EntryRenderer()
        showsRootHandles = true
    }
    private var updating = false

    init {
        add(JBScrollPane(tree), BorderLayout.CENTER)
        tree.addTreeSelectionListener {
            if (updating) return@addTreeSelectionListener
            val entry = (tree.lastSelectedPathComponent as? DefaultMutableTreeNode)?.userObject as? TreeEntry ?: return@addTreeSelectionListener
            if (entry.slot == null && entry.target == null) return@addTreeSelectionListener
            @Suppress("UNCHECKED_CAST")
            onSelect(entry.slot, entry.target as? MutableMap<String, Any?>)
        }
        tree.addMouseListener(object : java.awt.event.MouseAdapter() {
            override fun mouseClicked(e: java.awt.event.MouseEvent) {
                val entry = (tree.lastSelectedPathComponent as? DefaultMutableTreeNode)?.userObject as? TreeEntry ?: return
                if (e.clickCount != 2) return
                when {
                    entry.icon == "style" -> onOpen("style")
                    entry.icon == "parameter" -> onOpen("parameter")
                    entry.drag == "filter" -> onOpen("filter")
                    entry.icon == "band" && entry.slot == null -> onOpen("bands")
                    entry.icon == "crossband" -> onOpen("crossband")
                }
            }
        })
    }

    fun show(model: ReportModel?) {
        root.removeAllChildren()
        root.userObject = TreeEntry(model?.root?.text("name") ?: "Report", model?.dataSource, "report")
        fun title(item: Map<String, Any?>): String {
            val type = item.text("type") ?: "text"
            return item.text("name") ?: when (type) {
                "text" -> ReportCanvas.display(item.text("text") ?: "").lineSequence().firstOrNull()?.take(40) ?: "Label"
                else -> type.replaceFirstChar { it.uppercase() }
            }
        }
        // Öğeler; panelin içindekiler alt düğüm (yüzeyde panel seçilir, iç öğe özelliklerde).
        fun addItems(node: DefaultMutableTreeNode, items: List<Any?>, slot: String) {
            items.mapNotNull { it.mutableObj() }.forEach { item ->
                val type = item.text("type") ?: "text"
                val child = DefaultMutableTreeNode(TreeEntry(title(item), if (type == "text") null else type, type, target = item, slot = slot))
                if (type == "panel") addItems(child, item["items"].mutableArr().orEmpty(), slot)
                node.add(child)
            }
        }
        val bandsNode = DefaultMutableTreeNode(TreeEntry("Bands", "double-click to edit and reorder", "band"))
        model?.bands()?.forEach { band ->
            val node = DefaultMutableTreeNode(TreeEntry(band.label, null, "band", slot = band.slot))
            addItems(node, ReportModel.items(band.band), band.slot)
            bandsNode.add(node)
        }
        root.add(bandsNode)

        val cross = model?.root?.get("crossBandItems").mutableArr().orEmpty().mapNotNull { it.mutableObj() }
        if (cross.isNotEmpty()) {
            val node = DefaultMutableTreeNode(TreeEntry("Cross-Band Items", "double-click to edit", "crossband"))
            cross.forEach { c -> node.add(DefaultMutableTreeNode(TreeEntry(c.text("kind") ?: "Line", "${c.text("startBand") ?: "ReportHeader"} → ${c.text("endBand") ?: "ReportFooter"}", "crossband"))) }
            root.add(node)
        }

        val data = DefaultMutableTreeNode(TreeEntry("Data Source", model?.dataSource ?: "(none)", "source"))
        data.add(DefaultMutableTreeNode(TreeEntry("Filter", model?.root?.text("filterExpression") ?: "(none) — double-click to edit", "field", drag = "filter")))
        root.add(data)

        val parameters = DefaultMutableTreeNode(TreeEntry("Parameters", null, "parameter"))
        model?.root?.get("parameters").mutableArr().orEmpty().mapNotNull { it.mutableObj() }.forEach {
            parameters.add(DefaultMutableTreeNode(TreeEntry(it.text("name") ?: "?", it.text("type") ?: "String", "parameter")))
        }
        root.add(parameters)

        val calculated = DefaultMutableTreeNode(TreeEntry("Calculated Fields", null, "calculated"))
        model?.root?.get("calculatedFields").mutableArr().orEmpty().mapNotNull { it.mutableObj() }.forEach {
            calculated.add(DefaultMutableTreeNode(TreeEntry(it.text("name") ?: "?", it.text("expression"), "calculated")))
        }
        root.add(calculated)

        // Biçimlendirme kuralları: kuralı olan öğeler (seçince yüzeyde seçilir).
        val rules = DefaultMutableTreeNode(TreeEntry("Formatting Rules", null, "style"))
        model?.bands()?.forEach { band ->
            ReportModel.items(band.band).mapNotNull { it.mutableObj() }.forEach { item ->
                val count = item["rules"].mutableArr()?.size ?: 0
                if (count > 0) rules.add(DefaultMutableTreeNode(TreeEntry(title(item), "$count rule(s) in ${band.label}", "rule", drag = "rule", target = item, slot = band.slot)))
            }
        }
        if (rules.childCount > 0) root.add(rules)
        // Styles: adlı biçimler (çift tık Styles diyaloğunu açar)
        val styles = DefaultMutableTreeNode(TreeEntry("Styles", null, "style"))
        if (model != null) model.root["styles"].mutableObj()?.forEach { (name, value) ->
            val used = model.bands().sumOf { band ->
                ReportModel.items(band.band).mapNotNull { it.mutableObj() }.count { item ->
                    item.text("style").equals(name, ignoreCase = true) ||
                        item["rules"].mutableArr().orEmpty().any { it.mutableObj()?.text("style").equals(name, ignoreCase = true) }
                }
            }
            styles.add(DefaultMutableTreeNode(TreeEntry(name, "${value.mutableObj()?.size ?: 0} settings, used by $used", "style")))
        }
        root.add(styles)
        updating = true
        (tree.model as DefaultTreeModel).reload()
        for (i in 0 until tree.rowCount) tree.expandRow(i)
        updating = false
    }

    /** Yüzeydeki seçimi ağaçta göster. */
    fun highlight(slot: String?, item: Any?) {
        updating = true
        try {
            // Kural listesi atlanır (öğe bantlar altında).
            val match = root.depthFirstEnumeration().toList().filterIsInstance<DefaultMutableTreeNode>().filter {
                val entry = it.userObject as? TreeEntry ?: return@filter false
                entry.drag != "rule" && if (item != null) entry.target === item else entry.slot == slot && entry.target == null && slot != null
            }.minByOrNull { it.level }
            if (match != null) {
                val path = TreePath(match.path)
                tree.selectionPath = path
                tree.scrollPathToVisible(path)
            } else {
                tree.clearSelection()
            }
        } finally {
            updating = false
        }
    }
}

// ====================================================================== Group and Sort

/**
 * Group and Sort paneli (DevExpress'teki gibi): gruplar ve detay sıralaması tek tabloda. Gruplarda başlık ve altlık
 * bandı onay kutusuyla açılıp kapanır.
 */
internal class GroupSortPanel(private val project: Project, private val onChanged: (String) -> Unit) : JPanel(BorderLayout()) {
    private data class Row(val group: Boolean, val target: MutableMap<String, Any?>)

    private var model: ReportModel? = null
    private var rows: List<Row> = emptyList()

    private val tableModel = object : AbstractTableModel() {
        private val columns = arrayOf("", "Expression", "Descending", "Show Header", "Show Footer", "Sort Groups By (summary)", "Top N")
        override fun getRowCount() = rows.size
        override fun getColumnCount() = columns.size
        override fun getColumnName(column: Int) = columns[column]
        override fun getColumnClass(column: Int): Class<*> = if (column in 2..4) java.lang.Boolean::class.java else String::class.java
        override fun isCellEditable(row: Int, column: Int) = column >= 1 && (rows[row].group || column <= 2)

        override fun getValueAt(row: Int, column: Int): Any? {
            val r = rows[row]
            return when (column) {
                0 -> if (r.group) "Group" else "Sort"
                1 -> r.target.text("expression") ?: ""
                2 -> r.target.flag("descending")
                3 -> r.group && r.target["header"] != null
                4 -> r.group && r.target["footer"] != null
                5 -> if (!r.group) "" else (r.target.text("sortExpression") ?: "") + if (r.target.flag("sortDescending")) " desc" else ""
                else -> if (!r.group) "" else (r.target["top"] as? Number)?.toInt()?.toString() ?: ""
            }
        }

        override fun setValueAt(value: Any?, row: Int, column: Int) {
            val r = rows[row]
            when (column) {
                1 -> r.target["expression"] = value?.toString()?.trim() ?: ""
                2 -> r.target["descending"] = value == true
                3 -> r.target["header"] = if (value == true) linkedMapOf<String, Any?>("height" to 8.0, "items" to arrayListOf<Any?>()) else null
                4 -> r.target["footer"] = if (value == true) linkedMapOf<String, Any?>("height" to 8.0, "items" to arrayListOf<Any?>()) else null
                5 -> {
                    // "Sum([amount]) desc": grupları toplamlarına göre sırala; boş: grup ifadesine göre.
                    val text = value?.toString()?.trim().orEmpty()
                    val descending = text.endsWith(" desc", ignoreCase = true)
                    val expression = if (descending) text.dropLast(5).trim() else text.removeSuffix(" asc").trim()
                    if (expression.isEmpty()) {
                        r.target.remove("sortExpression")
                        r.target.remove("sortDescending")
                    } else {
                        r.target["sortExpression"] = expression
                        r.target["sortDescending"] = descending
                    }
                }
                6 -> {
                    val top = value?.toString()?.trim()?.toIntOrNull()
                    if (top == null || top <= 0) r.target.remove("top") else r.target["top"] = top
                }
            }
            onChanged("Group and sort")
        }
    }

    private val table = JBTable(tableModel).apply {
        setShowGrid(false)
        columnModel.getColumn(0).preferredWidth = 50
        columnModel.getColumn(1).preferredWidth = 260
        columnModel.getColumn(5).preferredWidth = 200
        columnModel.getColumn(6).preferredWidth = 60
    }

    init {
        val buttons = JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(4), 0)).apply {
            add(JButton("Add a Group").apply { addActionListener { addGroup() } })
            add(JButton("Add a Sort").apply { addActionListener { addSort() } })
            add(JButton("Delete").apply { addActionListener { delete() } })
            add(JButton("Move Up").apply { addActionListener { move(-1) } })
            add(JButton("Move Down").apply { addActionListener { move(1) } })
        }
        add(buttons, BorderLayout.NORTH)
        add(JBScrollPane(table), BorderLayout.CENTER)
    }

    fun show(model: ReportModel?) {
        this.model = model
        if (table.isEditing) table.cellEditor?.cancelCellEditing()
        rows = if (model == null) emptyList() else
            model.groups.mapNotNull { it.mutableObj() }.map { Row(true, it) } +
                (model.root["sort"].mutableArr()?.mapNotNull { it.mutableObj() }?.map { Row(false, it) } ?: emptyList())
        tableModel.fireTableDataChanged()
    }

    private fun addGroup() {
        val expression = Messages.showInputDialog(project, "Group by (field or expression), e.g. [city] or Year([orderDate]):", "Add a Group", null)?.trim() ?: return
        if (expression.isEmpty()) return
        model?.addGroup(expression)
        onChanged("Add group")
    }

    private fun addSort() {
        val current = model ?: return
        val expression = Messages.showInputDialog(project, "Sort rows by (field or expression), e.g. [orderDate]:", "Add a Sort", null)?.trim() ?: return
        if (expression.isEmpty()) return
        val list = current.root["sort"].mutableArr() ?: arrayListOf<Any?>().also { current.root["sort"] = it }
        list.add(linkedMapOf<String, Any?>("expression" to expression, "descending" to false))
        onChanged("Add sort")
    }

    private fun owner(row: Row): MutableList<Any?>? = if (row.group) model?.groups else model?.root?.get("sort").mutableArr()

    private fun delete() {
        val row = rows.getOrNull(table.selectedRow) ?: return
        owner(row)?.removeIf { it === row.target }
        onChanged(if (row.group) "Remove group" else "Remove sort")
    }

    private fun move(delta: Int) {
        val row = rows.getOrNull(table.selectedRow) ?: return
        val list = owner(row) ?: return
        val index = list.indexOfFirst { it === row.target }
        val target = index + delta
        if (index < 0 || target !in list.indices) return
        list.removeAt(index)
        list.add(target, row.target)
        onChanged(if (delta < 0) "Move up" else "Move down")
        val newRow = rows.indexOfFirst { it.target === row.target }
        if (newRow >= 0) table.selectionModel.setSelectionInterval(newRow, newRow)
    }
}

// ====================================================================== biçimlendirme çubuğu

/**
 * Biçimlendirme çubuğu (DevExpress'teki Font ve Alignment grupları): yazı boyutu, kalın, italik, metin hizası; çoklu
 * seçimde hizalama ve eşit boyut. Seçili metin öğelerine uygulanır.
 */
internal class FormatBar(private val canvas: ReportCanvas, private val onChanged: (String) -> Unit) : JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(3), JBUI.scale(2))) {
    private val size = ComboBox(arrayOf("7", "8", "9", "10", "11", "12", "14", "16", "18", "20", "24", "28", "36")).apply { isEditable = true; prototypeDisplayValue = "36  " }
    private val bold = JToggleButton("B").apply { font = font.deriveFont(Font.BOLD) }
    private val italic = JToggleButton("I").apply { font = font.deriveFont(Font.ITALIC) }
    private val underline = JToggleButton("U").apply { toolTipText = "Underline" }
    private val strikeout = JToggleButton("S").apply { toolTipText = "Strikeout" }
    private val family = ComboBox(arrayOf("", "Helvetica", "Arial", "Times New Roman", "Courier New", "Noto Sans", "Roboto")).apply {
        isEditable = true
        toolTipText = "Font family (empty: report font)"
        prototypeDisplayValue = "Times New Roman"
    }
    private val foreColor = JButton("A").apply { toolTipText = "Fore color" }
    private val backColor = JButton("▇").apply { toolTipText = "Back color" }
    private val alignLeft = JToggleButton("⫷")
    private val alignCenter = JToggleButton("≡")
    private val alignRight = JToggleButton("⫸")
    private var updating = false

    init {
        add(family); add(size); add(bold); add(italic); add(underline); add(strikeout); add(foreColor); add(backColor)
        add(separator())
        add(alignLeft.tip("Align text left")); add(alignCenter.tip("Center text")); add(alignRight.tip("Align text right"))
        add(separator())
        for ((label, kind, tip) in listOf(
            Triple("⇤", AlignKind.Lefts, "Align lefts"), Triple("↔", AlignKind.Centers, "Align centers"), Triple("⇥", AlignKind.Rights, "Align rights"),
            Triple("⤒", AlignKind.Tops, "Align tops"), Triple("↕", AlignKind.Middles, "Align middles"), Triple("⤓", AlignKind.Bottoms, "Align bottoms"),
            Triple("W=", AlignKind.SameWidth, "Make same width"), Triple("H=", AlignKind.SameHeight, "Make same height"), Triple("▣", AlignKind.SameSize, "Make same size"),
            Triple("◫", AlignKind.CenterInBand, "Center horizontally in band"), Triple("⊟", AlignKind.CenterVerticallyInBand, "Center vertically in band"),
            Triple("|↔|", AlignKind.SpaceAcross, "Make horizontal spacing equal"), Triple("↕=", AlignKind.SpaceDown, "Make vertical spacing equal"),
            Triple("→|", AlignKind.RemoveHorizontalSpace, "Remove horizontal spacing"), Triple("↓_", AlignKind.RemoveVerticalSpace, "Remove vertical spacing"),
            Triple("#", AlignKind.AlignToGrid, "Align to grid"),
        )) add(JButton(label).tip(tip).apply { addActionListener { canvas.align(kind) } })

        size.addActionListener { if (!updating) apply("Font size") { it["fontSize"] = size.selectedItem?.toString()?.replace(',', '.')?.toDoubleOrNull() } }
        bold.addActionListener { if (!updating) apply("Bold") { it["bold"] = bold.isSelected } }
        italic.addActionListener { if (!updating) apply("Italic") { it["italic"] = italic.isSelected } }
        underline.addActionListener { if (!updating) apply("Underline") { if (underline.isSelected) it["underline"] = true else it.remove("underline") } }
        strikeout.addActionListener { if (!updating) apply("Strikeout") { if (strikeout.isSelected) it["strikeout"] = true else it.remove("strikeout") } }
        family.addActionListener {
            if (!updating) apply("Font family") { val name = family.selectedItem?.toString()?.trim().orEmpty(); if (name.isEmpty()) it.remove("fontFamily") else it["fontFamily"] = name }
        }
        foreColor.addActionListener { chooseColor("color", "Fore color") }
        backColor.addActionListener { chooseColor("background", "Back color") }
        alignLeft.addActionListener { if (!updating) apply("Align") { it["align"] = "Left" } }
        alignCenter.addActionListener { if (!updating) apply("Align") { it["align"] = "Center" } }
        alignRight.addActionListener { if (!updating) apply("Align") { it["align"] = "Right" } }
    }

    private fun <T : JComponent> T.tip(text: String): T = apply { toolTipText = text }

    /** Renk seçici: seçili metin öğelerinin rengi ya da arka planı. */
    private fun chooseColor(key: String, title: String) {
        val item = texts().lastOrNull() ?: return
        val current = item.text(key)?.let { runCatching { Color.decode(it) }.getOrNull() } ?: Color.BLACK
        val chosen = javax.swing.JColorChooser.showDialog(this, title, current) ?: return
        apply(title) { it[key] = String.format("#%02X%02X%02X", chosen.red, chosen.green, chosen.blue) }
    }

    private fun separator() = JPanel().apply { preferredSize = java.awt.Dimension(JBUI.scale(8), JBUI.scale(16)); isOpaque = false }

    private fun texts() = canvas.selection.filter { (it.text("type") ?: "text") == "text" }

    private fun apply(name: String, change: (MutableMap<String, Any?>) -> Unit) {
        val items = texts()
        if (items.isEmpty()) return
        items.forEach(change)
        onChanged(name)
        refresh()
    }

    /** Seçime göre düğmelerin durumu. */
    fun refresh() {
        updating = true
        try {
            val item = texts().lastOrNull()
            val enabled = item != null
            listOf(family, size, bold, italic, underline, strikeout, foreColor, backColor, alignLeft, alignCenter, alignRight).forEach { it.isEnabled = enabled }
            family.selectedItem = item?.text("fontFamily") ?: ""
            underline.isSelected = item?.flag("underline") ?: false
            strikeout.isSelected = item?.flag("strikeout") ?: false
            size.selectedItem = item?.let { ReportJson.number(it.num("fontSize", 9.0)) } ?: "9"
            bold.isSelected = item?.flag("bold") ?: false
            italic.isSelected = item?.flag("italic") ?: false
            val align = item?.text("align") ?: "Left"
            alignLeft.isSelected = enabled && align == "Left"
            alignCenter.isSelected = enabled && align == "Center"
            alignRight.isSelected = enabled && align == "Right"
        } finally {
            updating = false
        }
    }
}
