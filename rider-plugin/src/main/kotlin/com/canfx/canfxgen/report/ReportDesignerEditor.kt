// ReportDesignerEditor.kt: .cfxreport düzenleyicisi: araç çubuğu, alan listesi, tuval, özellikler, denetim ve önizleme.
package com.canfx.canfxgen.report

import com.canfx.canfxgen.CanGenRunner
import com.canfx.canfxgen.Json
import com.canfx.canfxgen.arr
import com.canfx.canfxgen.obj
import com.canfx.canfxgen.str
import com.intellij.DynamicBundle
import com.intellij.icons.AllIcons
import com.intellij.ide.BrowserUtil
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.actionSystem.Separator
import com.intellij.openapi.actionSystem.ToggleAction
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.command.undo.DocumentReference
import com.intellij.openapi.command.undo.DocumentReferenceManager
import com.intellij.openapi.command.undo.DocumentReferenceProvider
import com.intellij.openapi.editor.Document
import com.intellij.openapi.editor.event.DocumentEvent
import com.intellij.openapi.editor.event.DocumentListener
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditor
import com.intellij.openapi.fileEditor.FileEditorPolicy
import com.intellij.openapi.fileEditor.FileEditorProvider
import com.intellij.openapi.fileEditor.FileEditorState
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.UserDataHolderBase
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.ui.OnePixelSplitter
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTabbedPane
import com.intellij.ui.jcef.JBCefApp
import com.intellij.ui.jcef.JBCefBrowser
import com.intellij.util.Alarm
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.beans.PropertyChangeListener
import java.io.File
import javax.swing.DefaultListModel
import javax.swing.JComponent
import javax.swing.JList
import javax.swing.JPanel

// ====================================================================== sağlayıcı

/** `.cfxreport` dosyaları tasarımcıda açılır; metin düzenleyicisi (JSON) yan sekmede kalır. */
class ReportEditorProvider : FileEditorProvider, DumbAware {
    override fun accept(project: Project, file: VirtualFile): Boolean {
        val accepted = file.name.endsWith(".cfxreport", ignoreCase = true)
        if (accepted) LOG.info("canfxgen report designer: accepts ${file.path}")
        return accepted
    }

    override fun acceptRequiresReadAction(): Boolean = false

    override fun createEditor(project: Project, file: VirtualFile): FileEditor {
        LOG.info("canfxgen report designer: opening ${file.path}")
        return try {
            ReportDesignerEditor(project, file)
        } catch (e: Throwable) {
            LOG.error("canfxgen report designer could not be opened for ${file.path}", e)
            throw e
        }
    }

    override fun getEditorTypeId(): String = "canfx-report-designer"

    override fun getPolicy(): FileEditorPolicy = FileEditorPolicy.HIDE_DEFAULT_EDITOR

    private companion object {
        val LOG = com.intellij.openapi.diagnostic.Logger.getInstance(ReportEditorProvider::class.java)
    }
}

/**
 * Tasarımcı sekmesi. Değişiklikler dosyanın belgesine yazılır: geri al / yinele IDE'nin kendi geçmişiyle çalışır
 * (belge referansı verildiği için Ctrl/Cmd+Z tasarımcıda da geçerli), Text sekmesindeki elle düzenleme tasarımcıya yansır.
 */
class ReportDesignerEditor(project: Project, private val file: VirtualFile) : UserDataHolderBase(), FileEditor, DocumentReferenceProvider {
    private val document: Document = FileDocumentManager.getInstance().getDocument(file) ?: error("No document for ${file.path}")
    private val panel = ReportDesignerPanel(project, file, document, this)

    override fun getComponent(): JComponent = panel

    override fun getPreferredFocusedComponent(): JComponent = panel.canvas

    override fun getName(): String = "Classic Designer"

    override fun setState(state: FileEditorState) = Unit

    override fun isModified(): Boolean = false

    override fun isValid(): Boolean = file.isValid

    override fun addPropertyChangeListener(listener: PropertyChangeListener) = Unit

    override fun removePropertyChangeListener(listener: PropertyChangeListener) = Unit

    override fun getFile(): VirtualFile = file

    override fun getDocumentReferences(): Collection<DocumentReference> = listOf(DocumentReferenceManager.getInstance().create(document))

    override fun dispose() = Unit
}

// ====================================================================== panel

/** Veri kaynağı ve alanları (canfxgen report schema). */
internal data class SourceInfo(val name: String, val caption: String?, val fields: List<FieldInfo>)

internal data class FieldInfo(val name: String, val type: String, val caption: String?, val format: String? = null)

/** Property Grid'in üstündeki nesne seçicinin satırı. */
private data class ObjectEntry(val label: String, val slot: String?, val item: MutableMap<String, Any?>?) {
    override fun toString() = label
}

/**
 * Tasarımcının yerleşimi (DevExpress son kullanıcı tasarımcısı gibi):
 * üstte araç çubuğu ve biçimlendirme çubuğu; solda Toolbox; ortada yüzey; sağ üstte Field List / Report Explorer;
 * sağ altta Property Grid (nesne seçiciyle); altta Group and Sort / Errors; en altta durum çubuğu.
 */
internal class ReportDesignerPanel(
    private val project: Project,
    private val file: VirtualFile,
    private val document: Document,
    private val owner: Disposable,
) : JPanel(BorderLayout()), ReportCanvasHost {
    override var model: ReportModel? = null
        private set

    val canvas = ReportCanvas(this)
    private val propertySearch = com.intellij.ui.SearchTextField(false)
    private val propertyDescription = com.intellij.ui.components.JBLabel(" ").apply {
        border = JBUI.Borders.empty(4, 6)
        verticalAlignment = javax.swing.SwingConstants.TOP
        preferredSize = java.awt.Dimension(JBUI.scale(100), JBUI.scale(48))
    }

    private fun escapeHtml(text: String) = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    private val properties = PropertyTable({ changed(it) }, { spec, current -> openExpression(spec.expression, spec.label, current) }, { current -> pickFont(current) })
    private val objects = ComboBox<ObjectEntry>()
    private val fieldList = FieldListPanel(project, { addFromList(it) }, { changed(it) })
    private val explorer = ReportExplorerPanel({ slot, item -> if (!selecting) canvas.select(slot, item) }) { node ->
        when (node) {
            "style" -> editStyles()
            "parameter" -> editParameters()
            "filter" -> editFilter()
            "bands" -> editBands()
            "crossband" -> editCrossBands()
        }
    }
    private val groupSort = GroupSortPanel(project) { changed(it) }
    private val formatBar = FormatBar(canvas) { changed(it) }
    private val messages = DefaultListModel<String>()
    private val messageList = JBList(messages)
    private val bottomTabs = JBTabbedPane()
    private val statusLabel = JBLabel(" ")
    private val zoomLabel = JBLabel("125%")
    private var sources: List<SourceInfo> = emptyList()
    private var functions: List<FunctionEntry> = emptyList()
    private var reportNames: List<String> = emptyList()
    private var writing = false
    private var selecting = false
    private var shownSelection: Any? = null
    private val validation = Alarm(Alarm.ThreadToUse.POOLED_THREAD, owner)
    private var preview: ReportPreviewDialog? = null

    private val directory: String get() = file.parent?.path ?: project.basePath ?: "."

    /** Mesajların dili: IDE'nin dili (canfxgen --lang). */
    private val language: String get() = DynamicBundle.getLocale().language.ifEmpty { "en" }

    init {
        add(JPanel(BorderLayout()).apply {
            add(toolbar(), BorderLayout.NORTH)
            add(formatBar.apply { border = JBUI.Borders.customLineBottom(JBUI.CurrentTheme.ToolWindow.borderColor()) }, BorderLayout.CENTER)
        }, BorderLayout.NORTH)

        val toolbox = JPanel(BorderLayout()).apply {
            add(title("Toolbox"), BorderLayout.NORTH)
            add(ToolboxPanel { canvas.addItem(it) }, BorderLayout.CENTER)
        }
        val surface = JBScrollPane(canvas).apply {
            verticalScrollBar.unitIncrement = JBUI.scale(16)
            horizontalScrollBar.unitIncrement = JBUI.scale(16)
            viewport.addChangeListener { canvas.repaint() } // cetveller kaydırınca yerinde kalsın
        }
        messageList.cellRenderer = MessageRenderer()
        messageList.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (e.clickCount == 2) messageList.selectedValue?.let { selectFromError(it) }
            }
        })
        bottomTabs.addTab("Group and Sort", groupSort)
        bottomTabs.addTab("Design Analyzer", JBScrollPane(messageList))
        val middle = OnePixelSplitter(true, 0.78f).apply {
            firstComponent = surface
            secondComponent = bottomTabs
        }

        val dataTabs = JBTabbedPane().apply {
            addTab("Field List", fieldList)
            addTab("Report Explorer", explorer)
        }
        objects.addActionListener {
            val entry = objects.selectedItem as? ObjectEntry ?: return@addActionListener
            if (!selecting) canvas.select(entry.slot, entry.item)
        }
        val propertyGrid = JPanel(BorderLayout()).apply {
            add(JPanel(BorderLayout()).apply {
                add(title("Properties"), BorderLayout.NORTH)
                add(objects, BorderLayout.CENTER)
                // Kategorili / alfabetik (DevExpress Property Grid düğmeleri)
                add(JPanel(java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 2, 0)).apply {
                    val categorized = javax.swing.JToggleButton(AllIcons.ObjectBrowser.SortByType, true).apply { toolTipText = "Categorized" }
                    val alphabetical = javax.swing.JToggleButton(AllIcons.ObjectBrowser.Sorted).apply { toolTipText = "Alphabetical" }
                    javax.swing.ButtonGroup().apply { add(categorized); add(alphabetical) }
                    categorized.addActionListener { properties.alphabetical = false }
                    alphabetical.addActionListener { properties.alphabetical = true }
                    add(categorized)
                    add(alphabetical)
                }, BorderLayout.SOUTH)
            }, BorderLayout.NORTH)
            add(JBScrollPane(properties), BorderLayout.CENTER)
            // Arama ve açıklama (DevExpress Property Grid'deki gibi)
            add(JPanel(BorderLayout()).apply {
                add(propertySearch, BorderLayout.NORTH)
                add(propertyDescription, BorderLayout.CENTER)
            }, BorderLayout.SOUTH)
        }
        propertySearch.addDocumentListener(object : com.intellij.ui.DocumentAdapter() {
            override fun textChanged(e: javax.swing.event.DocumentEvent) {
                properties.filter = propertySearch.text
            }
        })
        properties.selectionModel.addListSelectionListener {
            val spec = properties.selectedSpec
            propertyDescription.text = if (spec == null) " " else "<html><b>${escapeHtml(spec.label)}</b><br>${escapeHtml(spec.description ?: "JSON: ${spec.key}")}</html>"
        }
        val right = OnePixelSplitter(true, 0.45f).apply {
            firstComponent = dataTabs
            secondComponent = propertyGrid
        }
        val centerAndRight = OnePixelSplitter(false, 0.74f).apply {
            firstComponent = middle
            secondComponent = right
        }
        add(OnePixelSplitter(false, 0.13f).apply {
            firstComponent = toolbox
            secondComponent = centerAndRight
        }, BorderLayout.CENTER)

        add(JPanel(BorderLayout()).apply {
            border = javax.swing.BorderFactory.createCompoundBorder(JBUI.Borders.customLineTop(JBUI.CurrentTheme.ToolWindow.borderColor()), JBUI.Borders.empty(2, 8))
            add(statusLabel, BorderLayout.CENTER)
            add(JPanel().apply {
                isOpaque = false
                add(javax.swing.JButton("−").apply { addActionListener { zoom(-0.25) } })
                add(zoomLabel)
                add(javax.swing.JButton("+").apply { addActionListener { zoom(0.25) } })
            }, BorderLayout.EAST)
        }, BorderLayout.SOUTH)

        document.addDocumentListener(object : DocumentListener {
            override fun documentChanged(event: DocumentEvent) {
                if (!writing) ApplicationManager.getApplication().invokeLater({ reload() }, { project.isDisposed })
            }
        }, owner)

        reload()
        loadSources()
        // Düzenleyici oluşturulurken yazma işlemi yapılmaz (kaydetme): ilk denetim sonraya.
        ApplicationManager.getApplication().invokeLater({ scheduleValidate() }, { project.isDisposed })
    }

    private fun title(text: String) = JBLabel(text).apply {
        font = font.deriveFont(java.awt.Font.BOLD)
        border = JBUI.Borders.empty(4, 6)
    }

    private fun zoom(delta: Double) {
        canvas.zoom += delta
        zoomLabel.text = "${Math.round(canvas.zoom * 100)}%"
    }

    // ------------------------------------------------------------ dosya

    /** Belgeyi okur (ilk açılış, geri al, Text sekmesinde düzenleme); seçim bant + sıra ile korunur. */
    private fun reload() {
        val slot = canvas.selectedSlot
        val indexes = canvas.selectedIndexes
        val parsed = runCatching { Json.parse(document.text) }
        val root = parsed.getOrNull().mutableObj()
        if (root == null) {
            canvas.error = parsed.exceptionOrNull()?.message ?: "the file is not a JSON object"
            model = null
        } else {
            canvas.error = null
            model = ReportModel(root)
        }
        shownSelection = null
        refreshPanels()
        canvas.reselect(slot, indexes)
        canvas.revalidate()
    }

    /** Ağacı dosyaya yazar: tek geri alınabilir adım. */
    override fun changed(name: String) {
        val current = model ?: return
        val text = ReportJson.write(current.root)
        if (text != document.text) {
            writing = true
            try {
                WriteCommandAction.runWriteCommandAction(project, "Report Designer: $name", "canfx.report.designer", { document.setText(text) })
            } finally {
                writing = false
            }
        }
        shownSelection = null
        refreshPanels()
        canvas.revalidate()
        canvas.repaint()
        selectionChanged()
        scheduleValidate()
    }

    private fun refreshPanels() {
        val current = model
        fieldList.show(current, sources.firstOrNull { it.name.equals(current?.dataSource, ignoreCase = true) })
        explorer.show(current)
        groupSort.show(current)
        selecting = true
        try {
            objects.removeAllItems()
            if (current != null) {
                objects.addItem(ObjectEntry("Report", null, null))
                current.bands().forEach { band ->
                    objects.addItem(ObjectEntry(band.label, band.slot, null))
                    ReportModel.items(band.band).mapNotNull { it.mutableObj() }.forEachIndexed { i, item ->
                        val type = item.text("type") ?: "text"
                        objects.addItem(ObjectEntry("    ${item.text("name") ?: "$type${i + 1}"}  (${band.label})", band.slot, item))
                    }
                }
            }
        } finally {
            selecting = false
        }
    }

    override fun selectionChanged() {
        val current = model ?: return properties.show(emptyList())
        val band = canvas.selectedSlot?.let { current.band(it) }
        val item = canvas.editTarget
        formatBar.refresh()
        selecting = true
        try {
            explorer.highlight(band?.slot, item)
            for (i in 0 until objects.itemCount) {
                val entry = objects.getItemAt(i)
                if ((item != null && entry.item === item) || (item == null && entry.item == null && entry.slot == band?.slot)) {
                    objects.selectedIndex = i
                    break
                }
            }
        } finally {
            selecting = false
        }

        val many = canvas.selection.size > 1
        val key: Any? = if (many) canvas.selection.toList() else item ?: band?.band ?: current.root
        val same = if (many) (shownSelection as? List<*>)?.let { shown -> shown.size == canvas.selection.size && shown.indices.all { shown[it] === canvas.selection[it] } } == true
        else key === shownSelection
        if (same) {
            properties.refreshValues()
            return
        }
        shownSelection = key
        properties.show(when {
            many -> ReportPropertySpecs.multi(canvas.selection.toList(), styleNames())
            item != null -> ReportPropertySpecs.item(item, styleNames())
            band != null -> ReportPropertySpecs.band(current, band, styleNames(), sources.map { it.name })
            else -> ReportPropertySpecs.report(current, sources.map { it.name }, reportNames.filter { it != current.root.text("name") && it != file.nameWithoutExtension })
        })
    }

    override fun status(text: String) {
        statusLabel.text = text
    }

    override fun editText(item: MutableMap<String, Any?>) {
        val text = openExpression(ExpressionMode.Template, "Text", item.text("text") ?: "") ?: return
        item["text"] = text
        changed("Edit text")
    }

    /** Expression Editor: alanlar, hesaplanan alanlar, parametreler ve motorun fonksiyonları. */
    private fun openExpression(mode: ExpressionMode, label: String, current: String): String? {
        val report = model ?: return null
        val fields = sources.firstOrNull { it.name.equals(report.dataSource, ignoreCase = true) }?.fields.orEmpty()
        val calculated = report.root["calculatedFields"].mutableArr().orEmpty().mapNotNull { it.mutableObj()?.text("name") }
        val parameters = report.root["parameters"].mutableArr().orEmpty().mapNotNull { it.mutableObj()?.text("name") }
        val dialog = ReportExpressionDialog(project, "Expression Editor — $label", current, mode, fields, calculated, parameters, functions)
        return if (dialog.showAndGet()) dialog.result else null
    }

    /** Smart tag: seçili öğenin sık kullanılan ayarları (DevExpress'teki köşe oku). */
    override fun smartTag(item: MutableMap<String, Any?>, x: Int, y: Int) {
        val type = item.text("type") ?: "text"
        val group = DefaultActionGroup()
        when (type) {
            "text" -> {
                group.add(action("Edit Text…", "Opens the Expression Editor", AllIcons.Actions.Edit) { editText(item) })
                val bound = Regex("""^\{\[([^\]]+)]}$""").find(item.text("text")?.trim() ?: "")?.groupValues?.get(1)
                val field = bound ?: Regex("""^\{(?:Sum|Count|Avg|Min|Max)\(\[([^\]]+)]\)}$""").find(item.text("text")?.trim() ?: "")?.groupValues?.get(1)
                if (field != null) {
                    val summary = DefaultActionGroup("Summary", true)
                    summary.add(action("None", "Shows the field value", null) { item["text"] = "{[$field]}"; changed("Summary") })
                    for (kind in listOf("Sum", "Count", "Avg", "Min", "Max"))
                        summary.add(action(kind, "$kind([$field])", null) { item["text"] = "{$kind([$field])}"; changed("Summary") })
                    group.add(summary)
                }
                val format = DefaultActionGroup("Format", true)
                for ((label, value) in listOf("None" to null, "Number (N2)" to "N2", "Number (N0)" to "N0", "Currency (C2)" to "C2",
                    "Percent (P0)" to "P0", "Short date (d)" to "d", "dd.MM.yyyy" to "dd.MM.yyyy", "dd.MM.yyyy HH:mm" to "dd.MM.yyyy HH:mm"))
                    format.add(action(label, value ?: "No format", null) {
                        if (value == null) item.remove("format") else item["format"] = value
                        changed("Format")
                    })
                group.add(format)
                group.add(toggle("Can Grow", item, "canGrow", true))
                group.add(toggle("Word Wrap", item, "wordWrap", true))
            }
            "table" -> {
                group.add(action("Edit Cells…", "Rows and cells: text, merged columns / rows (col span, row span), alignment, colors", AllIcons.Actions.Edit) {
                    val dialog = ReportTableDialog(project, item) { openExpression(ExpressionMode.Template, "Cell text", it) }
                    if (!dialog.showAndGet()) return@action
                    item["rows"] = dialog.result
                    item["height"] = mm(dialog.result.mapNotNull { it.mutableObj() }.sumOf { it.num("height", 6.0) })
                    changed("Edit table cells")
                })
                group.add(action("Add Row", "Adds an empty row under the table", AllIcons.General.Add) {
                    val columns = item["columns"].mutableArr()?.size ?: 1
                    item["rows"].mutableArr()?.add(linkedMapOf<String, Any?>("cells" to ArrayList<Any?>(List(columns) { linkedMapOf<String, Any?>("text" to "") })))
                    item["height"] = item.num("height", 6.0) + 6.0
                    changed("Add row")
                })
                group.add(action("Add Column", "Adds a column at the right; the width is shared", AllIcons.General.Add) {
                    val columns = item["columns"].mutableArr() ?: return@action
                    val width = item.num("width")
                    val count = columns.size + 1
                    columns.clear()
                    repeat(count) { columns.add(mm(width / count)) }
                    item["rows"].mutableArr().orEmpty().mapNotNull { it.mutableObj() }.forEach { row ->
                        row["cells"].mutableArr()?.add(linkedMapOf<String, Any?>("text" to ""))
                    }
                    changed("Add column")
                })
                item["rows"].mutableArr()?.firstOrNull()?.mutableObj()?.let { first ->
                    group.add(toggle("First Row Is Header", first, "header", false))
                }
            }
            "chart" -> {
                val kinds = DefaultActionGroup("Chart Type", true)
                for (kind in listOf("Column", "Bar", "Line", "Area", "Pie", "Doughnut", "StackedColumn", "FullStackedColumn", "StackedBar", "FullStackedBar", "StackedArea", "Spline", "Point", "StepLine", "Scatter", "Bubble"))
                    kinds.add(action(kind, "$kind chart", null) { item["kind"] = kind; changed("Chart type") })
                group.add(kinds)
                group.add(action("Series…", "Series collection: value expressions, captions, colors, order", null) { editSeries(item) })
                group.add(action("Chart Wizard…", "Chart type, category, value and series in one page", null) {
                    val wizard = ReportChartWizard(project, item, currentFields())
                    if (wizard.showAndGet()) {
                        wizard.apply()
                        changed("Chart wizard")
                    }
                })
                group.add(action("Category…", "Expression the rows are grouped by", null) {
                    val category = openExpression(ExpressionMode.Expression, "Category", item.text("category") ?: "") ?: return@action
                    item["category"] = category
                    changed("Chart category")
                })
                group.add(toggle("Show Values", item, "showValues", false))
                group.add(toggle("Show Legend", item, "showLegend", true))
            }
            "pdf" -> {
                group.add(action("Load PDF…", "Embeds a PDF file into the item (its pages are printed as report pages)", AllIcons.Actions.MenuOpen) {
                    val chosen = com.intellij.openapi.fileChooser.FileChooser.chooseFile(
                        com.intellij.openapi.fileChooser.FileChooserDescriptorFactory.singleFile().withFileFilter { it.extension?.lowercase() == "pdf" },
                        project, null,
                    ) ?: return@action
                    item["data"] = java.util.Base64.getEncoder().encodeToString(chosen.contentsToByteArray())
                    item.remove("source")
                    changed("Load PDF")
                })
                group.add(action("PDF Source…", "Expression giving the PDF per row (byte[] field, base64, report image name)", null) {
                    val source = openExpression(ExpressionMode.Expression, "PDF source", item.text("source") ?: "") ?: return@action
                    if (source.isBlank()) item.remove("source") else item["source"] = source
                    changed("PDF source")
                })
            }
            "image" -> {
                group.add(action("Load Image…", "Embeds a PNG / JPEG / GIF / BMP file into the item", AllIcons.Actions.MenuOpen) {
                    val chosen = com.intellij.openapi.fileChooser.FileChooser.chooseFile(
                        com.intellij.openapi.fileChooser.FileChooserDescriptorFactory.singleFile()
                            .withFileFilter { it.extension?.lowercase() in setOf("png", "jpg", "jpeg", "gif", "bmp") },
                        project, null,
                    ) ?: return@action
                    item["data"] = java.util.Base64.getEncoder().encodeToString(chosen.contentsToByteArray())
                    item.remove("source")
                    changed("Load image")
                })
                group.add(action("Image Source…", "Expression giving the image per row (byte[] field, base64, report image name)", null) {
                    val source = openExpression(ExpressionMode.Expression, "Image source", item.text("source") ?: "") ?: return@action
                    if (source.isBlank()) item.remove("source") else item["source"] = source
                    changed("Image source")
                })
                val sizing = DefaultActionGroup("Sizing", true)
                for (mode in listOf("Normal", "Stretch", "Zoom", "Squeeze"))
                    sizing.add(action(mode, "$mode sizing", null) { item["sizing"] = mode; changed("Image sizing") })
                group.add(sizing)
            }
            "checkbox" -> {
                group.add(expressionAction("Checked…", "Expression for the check state (true / false / null)", item, "checked", ExpressionMode.Expression))
                group.add(expressionAction("Text…", "Label next to the box", item, "text", ExpressionMode.Template))
            }
            "barcode" -> {
                val symbology = DefaultActionGroup("Symbology", true)
                for (kind in listOf("Code128", "Code39", "Ean13", "QRCode"))
                    symbology.add(action(kind, "$kind barcode", null) { item["symbology"] = kind; changed("Barcode symbology") })
                group.add(symbology)
                group.add(expressionAction("Text…", "Encoded value", item, "text", ExpressionMode.Template))
                group.add(toggle("Show Text", item, "showText", true))
            }
            "sparkline", "gauge" -> {
                group.add(expressionAction("Value…", "Expression of the value", item, "value", ExpressionMode.Expression))
                if (type == "gauge") group.add(expressionAction("Target…", "Target marker", item, "target", ExpressionMode.Expression))
            }
            "pageinfo" -> {
                val kinds = DefaultActionGroup("Kind", true)
                for (kind in listOf("PageNumber", "NumberOfTotal", "TotalPages", "DateTime", "RowNumber"))
                    kinds.add(action(kind, kind, null) { item["kind"] = kind; changed("Page info kind") })
                group.add(kinds)
            }
            "subreport" -> group.add(action("Choose Report…", "Picks a report from the project", AllIcons.Actions.Find) {
                val choice = Messages.showEditableChooseDialog("Report to embed:", "Subreport", null, reportNames.toTypedArray(), item.text("reportName") ?: reportNames.firstOrNull() ?: "", null)
                if (!choice.isNullOrBlank()) {
                    item["reportName"] = choice
                    changed("Choose report")
                }
            })
        }
        if (type != "pagebreak") {
            group.add(action("Formatting Rules…", "Conditional styles and visibility (e.g. even rows, large amounts)", null) { editRules(item) })
            val navigation = DefaultActionGroup("Navigation", true)
            navigation.add(expressionAction("Bookmark…", "Text shown in the document map", item, "bookmark", ExpressionMode.Template))
            navigation.add(expressionAction("Hyperlink…", "URL (https://…, mailto:…) or #anchor", item, "url", ExpressionMode.Template))
            navigation.add(expressionAction("Anchor…", "Name that #anchor links jump to", item, "anchor", ExpressionMode.Template))
            navigation.add(action("Drill-through Report…", "Opens another report with parameters when clicked in the viewer", null) {
                val choice = Messages.showEditableChooseDialog("Report to open:", "Drill-through", null, reportNames.toTypedArray(),
                    item["drillThrough"].mutableObj()?.text("report") ?: reportNames.firstOrNull() ?: "", null)
                if (choice == null) return@action
                if (choice.isBlank()) item.remove("drillThrough")
                else (item["drillThrough"].mutableObj() ?: linkedMapOf<String, Any?>("parameters" to linkedMapOf<String, Any?>()).also { item["drillThrough"] = it })["report"] = choice
                changed("Drill-through")
            })
            if (type == "text") navigation.add(expressionAction("Interactive Sorting…", "Field the detail is sorted by when the header is clicked", item, "sortField", ExpressionMode.Expression))
            group.add(navigation)
        }
        group.add(Separator.getInstance())
        group.add(action("Visible When…", "Expression that decides whether the item prints", null) {
            val visible = openExpression(ExpressionMode.Expression, "Visible", item.text("visible") ?: "") ?: return@action
            if (visible.isBlank()) item.remove("visible") else item["visible"] = visible
            changed("Visible when")
        })
        group.add(action("Delete", "Deletes the item", AllIcons.General.Remove) { canvas.deleteSelected() })
        val popup = ActionManager.getInstance().createActionPopupMenu("CanFxReportSmartTag", group)
        popup.component.show(canvas, x, y)
    }

    /** Smart tag: ifadeyi Expression Editor ile düzenler; boş bırakılırsa anahtar silinir. */
    private fun expressionAction(label: String, description: String, item: MutableMap<String, Any?>, key: String, mode: ExpressionMode) =
        action(label, description, null) {
            val value = openExpression(mode, label.removeSuffix("…"), item.text(key) ?: "") ?: return@action
            if (value.isBlank()) item.remove(key) else item[key] = value
            changed(label.removeSuffix("…"))
        }

    /** Detay raporu: alt kaynak ve ilişki (ana anahtar = alt anahtar) sorulur; boş detay bandıyla eklenir. */
    private fun addDetailReport() {
        val current = model ?: return
        val names = sources.map { it.name }.filterNot { it.equals(current.dataSource, ignoreCase = true) }.toTypedArray()
        val source = Messages.showEditableChooseDialog("Data source of the related rows:", "Add Detail Report", null, names, names.firstOrNull() ?: "", null)
            ?.trim()?.takeIf { it.isNotEmpty() } ?: return
        val parent = Messages.showInputDialog(project, "Key of the master row (expression), e.g. [id]:", "Add Detail Report", null, "[id]", null)
            ?.trim()?.takeIf { it.isNotEmpty() } ?: return
        val child = Messages.showInputDialog(project, "Matching key of the related rows, e.g. [orderId]:", "Add Detail Report", null, "", null)
            ?.trim()?.takeIf { it.isNotEmpty() } ?: return
        current.addDetailReport(source, parent, child)
        val slot = "detailReports[${current.existingDetails.size - 1}].detail"
        canvas.select(slot, null)
        changed("Add detail report")
    }

    private fun styleNames(): List<String> = model?.root?.get("styles").mutableObj()?.keys?.toList().orEmpty()

    private fun currentFields(): List<FieldInfo> =
        sources.firstOrNull { it.name.equals(model?.dataSource, ignoreCase = true) }?.fields.orEmpty()

    /** Report Wizard: raporun içeriği sihirbazın ürettiğiyle değişir (ad korunur; geri alınabilir). */
    private fun runWizard() {
        val current = model ?: return
        if (sources.isEmpty()) {
            Messages.showInfoMessage(project, "No [ReportSource] types were found in the project.", "Report Wizard")
            return
        }
        val hasContent = current.bands().any { ReportModel.items(it.band).isNotEmpty() }
        if (hasContent && Messages.showYesNoDialog(project, "Replace the current report layout?", "Report Wizard", null) != Messages.YES) return
        val dialog = ReportWizardDialog(project, sources, current.dataSource)
        if (!dialog.showAndGet()) return
        val choices = dialog.choices ?: return
        val built = ReportWizardBuilder.build(choices, current.root.text("name"))
        current.root["schemaVersion"]?.let { built["schemaVersion"] = it }
        current.root.clear()
        current.root.putAll(built)
        canvas.select(null, null)
        changed("Report Wizard")
    }

    /** Edit Parameters: parametre listesi kopyada düzenlenir, OK ile yazılır. */
    private fun editParameters() {
        val current = model ?: return
        val dialog = ReportParametersDialog(project, current.root["parameters"].mutableArr().orEmpty(), currentFields().map { it.name }, sources.map { it.name })
        if (!dialog.showAndGet()) return
        if (dialog.result.isEmpty()) current.root.remove("parameters") else current.root["parameters"] = ArrayList<Any?>(dialog.result)
        changed("Parameters")
    }

    /** Edit and Reorder Bands: sabit bantlar, grup ve detay raporu sırası. */
    private fun editBands() {
        val current = model ?: return
        val dialog = ReportBandsDialog(project, current)
        if (!dialog.showAndGet()) return
        dialog.apply()
        canvas.select(null, null)
        changed("Edit and reorder bands")
    }

    /** Grafik serileri düzenleyicisi. */
    private fun editSeries(item: MutableMap<String, Any?>) {
        val dialog = ChartSeriesDialog(project, item["series"].mutableArr().orEmpty()) { openExpression(ExpressionMode.Expression, "Series value", it) }
        if (!dialog.showAndGet()) return
        item["series"] = ArrayList<Any?>(dialog.result.ifEmpty { listOf(linkedMapOf<String, Any?>("value" to "Count()")) })
        changed("Chart series")
    }

    /** Galeriye ekler: seçili öğeler, seçili bant ya da bütün rapor (şablon). */
    private fun galleryAdd(kind: String) {
        val current = model ?: return
        val value: Any? = when (kind) {
            "items" -> canvas.selection.takeIf { it.isNotEmpty() }?.let { ArrayList<Any?>(it) }
            "band" -> canvas.selectedSlot?.let { current.band(it)?.band }
            else -> current.root
        } ?: return Messages.showInfoMessage(project, if (kind == "band") "Select a band first." else "Select items first.", "Gallery")
        val name = Messages.showInputDialog(project, "Name in the gallery:", "Add to Gallery", null, current.root.text("name") ?: "", null)?.trim()?.takeIf { it.isNotEmpty() } ?: return
        ReportGallery.add(GalleryEntry(name, kind, value))
        status("Saved to gallery: $name")
    }

    /** Galeriden: öğeler seçili banda eklenir, bant seçili bandın yerine geçer (yükseklik ve öğeler). */
    private fun galleryInsert() {
        val current = model ?: return
        val dialog = ReportGalleryDialog(project, setOf("items", "band"), "Insert from Gallery")
        if (!dialog.showAndGet()) return
        val entry = dialog.selected ?: return
        val band = current.band(canvas.selectedSlot ?: "detail") ?: current.band("detail") ?: return
        when (entry.kind) {
            "items" -> ReportModel.items(band.band).addAll((ReportModel.deepCopy(entry.value) as? List<*>).orEmpty())
            else -> ReportModel.deepCopy(entry.value).mutableObj()?.let { saved ->
                band.band.clear()
                band.band.putAll(saved)
            }
        }
        changed("Insert from gallery")
    }

    /** Şablondan: raporun düzeni şablonla değişir (ad ve veri kaynağı korunur; geri alınabilir). */
    private fun galleryTemplate() {
        val current = model ?: return
        val dialog = ReportGalleryDialog(project, setOf("report"), "New from Template")
        if (!dialog.showAndGet()) return
        val template = ReportModel.deepCopy(dialog.selected?.value).mutableObj() ?: return
        val keep = listOf("name", "dataSource", "schemaVersion").associateWith { current.root[it] }
        current.root.clear()
        current.root.putAll(template)
        keep.forEach { (key, value) -> if (value != null) current.root[key] = value }
        canvas.select(null, null)
        changed("New from template")
    }

    /** Veri kaynağı sihirbazı: kayıt kodu panoya, raporun kaynağı ayarlanır. */
    private fun dataSourceWizard() {
        val current = model ?: return
        val dialog = ReportDataSourceWizard(project)
        if (!dialog.showAndGet()) return
        com.intellij.openapi.ide.CopyPasteManager.getInstance().setContents(java.awt.datatransfer.StringSelection(dialog.code()))
        if (dialog.sourceName.isNotEmpty()) {
            current.root["dataSource"] = dialog.sourceName
            changed("Data source")
        }
        Messages.showInfoMessage(project, "The registration code was copied to the clipboard; add it to AddCanReporting() in Program.cs:\n\n${dialog.code()}", "Data Source Wizard")
    }

    /** Kural sayfası (adlı kurallar). */
    private fun editRuleSheet() {
        val current = model ?: return
        val dialog = ReportRuleSheetDialog(project, current.root["ruleSheet"].mutableObj().orEmpty(), styleNames()) { openExpression(ExpressionMode.Expression, "Condition", it) }
        if (!dialog.showAndGet()) return
        if (dialog.result.isEmpty()) current.root.remove("ruleSheet") else current.root["ruleSheet"] = dialog.result
        changed("Rule sheet")
    }

    /** Çapraz bant öğeleri tablosu. */
    private fun editCrossBands() {
        val current = model ?: return
        val dialog = ReportCrossBandDialog(project, current)
        if (!dialog.showAndGet()) return
        if (dialog.result.isEmpty()) current.root.remove("crossBandItems") else current.root["crossBandItems"] = ArrayList<Any?>(dialog.result)
        changed("Cross-band items")
    }

    /** Filter Editor: raporun satır süzgeci (filterExpression). */
    private fun editFilter() {
        val current = model ?: return
        val dialog = ReportFilterDialog(project, currentFields(), current.root.text("filterExpression") ?: "")
        if (!dialog.showAndGet()) return
        if (dialog.result.isEmpty()) current.root.remove("filterExpression") else current.root["filterExpression"] = dialog.result
        changed("Filter")
    }

    /** Styles diyaloğu: adlı biçimler; yeniden adlandırma öğelere ve kurallara da yansır. */
    private fun editStyles() {
        val current = model ?: return
        val existing = current.root["styles"].mutableObj().orEmpty()
        val dialog = ReportStylesDialog(project, existing)
        if (!dialog.showAndGet()) return
        val removed = existing.keys.filter { old -> old !in dialog.renames.keys && dialog.result.keys.none { it.equals(old, ignoreCase = true) } }.toSet()
        if (dialog.result.isEmpty()) current.root.remove("styles") else current.root["styles"] = dialog.result
        ReportStylesDialog.applyRenames(current, dialog.renames, removed)
        shownSelection = null
        changed("Edit styles")
    }

    /** Translations: rapordaki metinlerin diğer dillerdeki karşılıkları (`translations`). */
    private fun editTranslations() {
        val current = model ?: return
        val dialog = ReportTranslationsDialog(project, ReportTranslationsDialog.texts(current), current.root["translations"].mutableObj().orEmpty(), current.root.text("culture"))
        if (!dialog.showAndGet()) return
        if (dialog.result.isEmpty()) current.root.remove("translations") else current.root["translations"] = dialog.result
        changed("Edit translations")
    }

    /** Öğenin biçimlendirme kuralları (koşul + biçim). */
    private fun editRules(item: MutableMap<String, Any?>) {
        val dialog = ReportRulesDialog(project, item["rules"].mutableArr().orEmpty(), styleNames()) { openExpression(ExpressionMode.Expression, "Condition", it) }
        if (!dialog.showAndGet()) return
        val rules = dialog.result.filter { !it.text("condition").isNullOrBlank() }
        if (rules.isEmpty()) item.remove("rules") else item["rules"] = ArrayList<Any?>(rules)
        changed("Formatting rules")
    }

    private fun toggle(label: String, item: MutableMap<String, Any?>, key: String, default: Boolean) = object : ToggleAction(label) {
        override fun getActionUpdateThread() = ActionUpdateThread.EDT
        override fun isSelected(e: AnActionEvent) = item.flag(key, default)
        override fun setSelected(e: AnActionEvent, state: Boolean) {
            if (state == default) item.remove(key) else item[key] = state
            changed(label)
        }
    }

    /** Alan listesinden çift tık: seçili banda (yoksa detaya) eklenir. */
    private fun addFromList(drag: String) {
        when {
            drag.startsWith("field:") -> canvas.addItem("text", null, 0.0, 0.0, "{[${drag.removePrefix("field:").substringBefore('|')}]}")
            drag.startsWith("param:") -> canvas.addItem("text", null, 0.0, 0.0, "{?${drag.removePrefix("param:")}}")
        }
    }

    /** Hata satırındaki yol (ör. "Groups[0].Header.Items[2]: ...") öğeyi seçer. */
    private fun selectFromError(message: String) {
        // Detay raporunun hatası: "DetailReports[0] → Detail.Items[1]: ..."
        Regex("""DetailReports\[(\d+)](?:\s*\([^)]*\))?\s*→\s*(ReportHeader|Detail|ReportFooter|NoData|Groups\[\d+]\.(?:Header|Footer))(?:\.Items\[(\d+)])?""").find(message)?.let { detail ->
            val rest = detail.groupValues[2].replaceFirstChar { it.lowercase() }.replace(".Header", ".header").replace(".Footer", ".footer")
            val slot = "detailReports[${detail.groupValues[1]}].$rest"
            val band = model?.band(slot) ?: return
            canvas.select(slot, detail.groupValues[3].toIntOrNull()?.let { ReportModel.items(band.band).getOrNull(it).mutableObj() })
            return
        }
        val match = Regex("""(ReportHeader|PageHeader|Detail|ReportFooter|PageFooter|NoData|Groups\[\d+]\.(?:Header|Footer))(?:\.Items\[(\d+)])?""").find(message) ?: return
        val slot = match.groupValues[1].replaceFirstChar { it.lowercase() }.replace(".Header", ".header").replace(".Footer", ".footer")
        val band = model?.band(slot) ?: return
        val item = match.groupValues[2].toIntOrNull()?.let { ReportModel.items(band.band).getOrNull(it).mutableObj() }
        canvas.select(slot, item)
    }

    /** canfxgen report schema: [ReportSource] ile işaretli tipler (kod derlenmeden). */
    private fun loadSources() {
        ApplicationManager.getApplication().executeOnPooledThread {
            val result = CanGenRunner.run(directory, "report", "schema", "--lang", language)
            val loaded = result.json["sources"].arr().map { it.obj() }.map { source ->
                SourceInfo(
                    source.str("name") ?: "",
                    source.str("caption"),
                    source["fields"].arr().map { it.obj() }.map { FieldInfo(it.str("name") ?: "", it.str("type") ?: "", it.str("caption"), it.str("format")) },
                )
            }
            ApplicationManager.getApplication().invokeLater({
                sources = loaded
                if (!result.ok) messages.addElement("✖ ${result.error ?: "canfxgen report schema failed"}")
                refreshPanels()
                shownSelection = null
                selectionChanged()
            }, { project.isDisposed })
        }
        // Fonksiyonlar (Expression Editor) ve projedeki raporlar (Subreport smart tag)
        ApplicationManager.getApplication().executeOnPooledThread {
            val loaded = CanGenRunner.run(directory, "report", "functions", "--json", "--lang", language).json["functions"].arr().map { it.obj() }.map {
                FunctionEntry(it.str("name") ?: "", it.str("signature") ?: "", it.str("description") ?: "", it["returnType"]?.toString())
            }
            val names = CanGenRunner.run(directory, "report", "list", "--json").json["reports"].arr().mapNotNull { it.obj().str("name") }
            ApplicationManager.getApplication().invokeLater({
                functions = loaded
                reportNames = names
            }, { project.isDisposed })
        }
    }

    // ------------------------------------------------------------ denetim ve önizleme

    private fun save() {
        ApplicationManager.getApplication().runWriteAction { FileDocumentManager.getInstance().saveDocument(document) }
    }

    /** Değişiklikten kısa süre sonra denetler (çalışma zamanıyla aynı motor: canfxgen report validate). */
    private fun scheduleValidate() {
        save()
        validation.cancelAllRequests()
        validation.addRequest({
            val result = CanGenRunner.run(directory, "report", "validate", file.path, "--lang", language)
            ApplicationManager.getApplication().invokeLater({
                messages.clear()
                when {
                    !result.ok -> messages.addElement("✖ ${result.error ?: "canfxgen report validate failed"}")
                    result.json["valid"] == true -> messages.addElement("✔ No errors")
                    else -> result.json["errors"].arr().mapNotNull { it as? String }.forEach { messages.addElement("✖ $it") }
                }
                // Yerleşim uyarıları (çalıştırmadan): çakışma, taşma, boş metin ...
                model?.let { current -> ReportAnalyzer.analyze(current).forEach { messages.addElement(it) } }
                val errors = (0 until messages.size()).count { messages.get(it).startsWith("✖") }
                val warnings = (0 until messages.size()).count { messages.get(it).startsWith("⚠") }
                bottomTabs.setTitleAt(1, when {
                    errors == 0 && warnings == 0 -> "Design Analyzer"
                    else -> "Design Analyzer (" + listOfNotNull(errors.takeIf { it > 0 }?.let { "$it errors" }, warnings.takeIf { it > 0 }?.let { "$it warnings" }).joinToString(", ") + ")"
                })
                if (errors > 0) bottomTabs.selectedIndex = 1
            }, { project.isDisposed })
        }, 600)
    }

    /**
     * Yazı tipi seçici (Google Fonts): katalog canfxgen'den; seçilen aile indirilmemişse arka planda iner (önizleme
     * `--download-fonts` ile aynı önbelleği kullanır).
     */
    private fun pickFont(current: String): String? {
        val families = ReportFontDialog.load(project, directory) ?: return null
        val dialog = ReportFontDialog(project, families, current)
        if (!dialog.showAndGet()) return null
        val chosen = dialog.result ?: return null
        if (families.firstOrNull { it.family == chosen }?.installed != true) {
            status("Downloading $chosen from Google Fonts…")
            ReportFontDialog.install(directory, chosen) { ok, error ->
                if (!project.isDisposed) status(if (ok) "$chosen downloaded (Google Fonts)." else "⚠ $chosen could not be downloaded: ${error ?: "unknown error"}")
            }
        }
        return chosen
    }

    private fun runPreview(pdf: Boolean) = runPreview(if (pdf) "pdf" else "html")

    /** Önizleme: html IDE içinde (JCEF), diğer biçimler (pdf, xlsx, csv, docx) sistemin uygulamasıyla açılır. */
    private fun runPreview(format: String) {
        save()
        val pdf = format != "html"
        val output = File(System.getProperty("java.io.tmpdir"), "canfx-report-preview/${file.nameWithoutExtension}.$format")
        ApplicationManager.getApplication().executeOnPooledThread {
            val result = CanGenRunner.run(directory, "report", "preview", file.path, "--format", format, "--output", output.path, "--lang", language, "--download-fonts")
            ApplicationManager.getApplication().invokeLater({
                if (!result.ok) {
                    Messages.showErrorDialog(project, result.error ?: "canfxgen report preview failed.", "Report Preview")
                    return@invokeLater
                }
                val warnings = result.json["warnings"].arr().mapNotNull { it as? String }
                status("Preview: ${(result.json["pages"] as? Number)?.toInt() ?: 0} page(s), ${(result.json["rows"] as? Number)?.toInt() ?: 0} fake row(s)" +
                    if (warnings.isEmpty()) "" else "  ⚠ " + warnings.joinToString("; "))
                if (pdf || !JBCefApp.isSupported()) {
                    BrowserUtil.browse(output)
                    return@invokeLater
                }
                val dialog = preview?.takeIf { it.isShowing } ?: ReportPreviewDialog(project, file.nameWithoutExtension).also { preview = it; it.show() }
                dialog.load(output)
            }, { project.isDisposed })
        }
    }

    // ------------------------------------------------------------ araç çubuğu

    private fun action(text: String, description: String, icon: javax.swing.Icon?, run: () -> Unit) = object : AnAction(text, description, icon), DumbAware {
        override fun actionPerformed(e: AnActionEvent) = run()
        override fun getActionUpdateThread() = ActionUpdateThread.EDT
    }

    private fun toolbar(): JComponent {

        val bands = DefaultActionGroup("Bands", true).apply {
            templatePresentation.icon = AllIcons.Actions.GroupBy
            for ((slot, label) in ReportModel.FIXED_BANDS) {
                add(object : ToggleAction(label), DumbAware {
                    override fun isSelected(e: AnActionEvent) = model?.band(slot) != null
                    override fun setSelected(e: AnActionEvent, state: Boolean) {
                        val current = model ?: return
                        if (state) current.addBand(slot) else current.removeBand(slot)
                        canvas.select(if (state) slot else null, null)
                        changed(if (state) "Add $label" else "Remove $label")
                    }
                    override fun getActionUpdateThread() = ActionUpdateThread.EDT
                })
            }
        }

        val group = DefaultActionGroup().apply {
            // IDE'nin geri al / yinele eylemleri (her tasarım değişikliği tek adım)
            ActionManager.getInstance().getAction("\$Undo")?.let { add(it) }
            ActionManager.getInstance().getAction("\$Redo")?.let { add(it) }
            add(action("Cut", "Cuts the selected items", AllIcons.Actions.MenuCut) { canvas.cutSelected() })
            add(action("Copy", "Copies the selected items", AllIcons.Actions.Copy) { canvas.copySelected() })
            add(action("Paste", "Pastes into the selected band", AllIcons.Actions.MenuPaste) { canvas.paste() })
            add(Separator.create())
            add(action("Styles…", "Named styles used by items and formatting rules", AllIcons.General.Settings) { editStyles() })
            add(action("Report Wizard…", "Builds a report from a data source, fields, groups and summaries", AllIcons.Actions.Lightning) { runWizard() })
            add(action("Rule Sheet…", "Named formatting rules that items use by name", AllIcons.General.Filter) { editRuleSheet() })
            add(DefaultActionGroup("Gallery", true).apply {
                templatePresentation.icon = AllIcons.Nodes.Folder
                add(action("Add Selected Items to Gallery…", "Saves the selected items for reuse in any report", null) { galleryAdd("items") })
                add(action("Add Selected Band to Gallery…", "Saves the selected band with its items", null) { galleryAdd("band") })
                add(action("Insert from Gallery…", "Inserts saved items or a band into the selected band", null) { galleryInsert() })
                add(Separator.create())
                add(action("Save Report as Template…", "Saves the whole report layout as a template", null) { galleryAdd("report") })
                add(action("New from Template…", "Replaces this report with a saved template (undoable)", null) { galleryTemplate() })
            })
            add(action("Data Source Wizard…", "Excel / JSON / SQL source: registration code and the report's data source", AllIcons.Nodes.DataTables) { dataSourceWizard() })
            add(action("Parameters…", "Report parameters: types, defaults, values and cascading lookups", AllIcons.Nodes.Parameter) { editParameters() })
            add(action("Filter…", "Visual filter editor for the report's rows (FilterExpression)", AllIcons.General.Filter) { editFilter() })
            add(action("Translations…", "Texts of the report in other languages", AllIcons.Actions.Edit) { editTranslations() })
            add(Separator.create())
            add(action("Preview", "Renders the report with fake data (canfxgen report preview)", AllIcons.Actions.Preview) { runPreview(pdf = false) })
            add(action("Preview PDF", "Renders the report with fake data as PDF", AllIcons.Actions.Download) { runPreview(pdf = true) })
            add(action("Preview Excel", "Renders the report with fake data as an Excel file", AllIcons.FileTypes.Text) { runPreview("xlsx") })
            add(action("Preview Word", "Renders the report with fake data as a Word (DOCX) file", AllIcons.FileTypes.Text) { runPreview("docx") })
            add(action("Preview Excel 97-2003", "Renders the report with fake data as an Excel 97-2003 (XLS) file", AllIcons.FileTypes.Text) { runPreview("xls") })
            add(action("Preview RTF", "Renders the report with fake data as a Rich Text (RTF) file", AllIcons.FileTypes.Text) { runPreview("rtf") })
            add(action("Preview Text", "Renders the report with fake data as a plain text file", AllIcons.FileTypes.Text) { runPreview("txt") })
            add(action("Validate", "Checks the report with the runtime engine (canfxgen report validate)", AllIcons.Actions.Checked) { scheduleValidate() })
            add(Separator.create())
            add(bands)
            add(action("Edit and Reorder Bands…", "Turns bands on and off, reorders groups and detail reports", AllIcons.Actions.MoveUp) { editBands() })
            add(action("Cross-Band Items…", "Lines and boxes that span from one band to another (CrossBandLine / CrossBandBox)", AllIcons.Actions.SplitVertically) { editCrossBands() })
            add(action("Add Detail Report…", "Master-detail: related rows printed under each detail row (DetailReport band)", AllIcons.General.Add) { addDetailReport() })
            add(Separator.create())
            add(action("Designer Options…", "Grid spacing and snapping", AllIcons.General.GearPlain) {
                val dialog = DesignerOptionsDialog(project, canvas.options)
                if (dialog.showAndGet()) {
                    canvas.options = dialog.result
                    dialog.result.save()
                }
            })
            add(action("Zoom In", "Zoom in", AllIcons.General.ZoomIn) { zoom(0.25) })
            add(action("Zoom Out", "Zoom out", AllIcons.General.ZoomOut) { zoom(-0.25) })
            add(action("Reload Fields", "Reads the [ReportSource] types again", AllIcons.Actions.Refresh) { loadSources() })
        }
        return ActionManager.getInstance().createActionToolbar("CanFxReportDesigner", group, true).apply { targetComponent = this@ReportDesignerPanel }.component
    }

    private class MessageRenderer : ColoredListCellRenderer<String>() {
        override fun customizeCellRenderer(list: JList<out String>, value: String?, index: Int, selected: Boolean, hasFocus: Boolean) {
            value ?: return
            append(value, when {
                value.startsWith("✖") -> SimpleTextAttributes.ERROR_ATTRIBUTES
                value.startsWith("⚠") -> SimpleTextAttributes(SimpleTextAttributes.STYLE_PLAIN, com.intellij.ui.JBColor.ORANGE)
                else -> SimpleTextAttributes.REGULAR_ATTRIBUTES
            })
        }
    }
}

// ====================================================================== önizleme penceresi

/** HTML önizleme (JCEF). Pencere açıkken yeni önizleme aynı pencerede yenilenir. */
internal class ReportPreviewDialog(project: Project, name: String) : DialogWrapper(project, false) {
    private val browser = JBCefBrowser()

    init {
        title = "Preview: $name (fake data)"
        isModal = false
        Disposer.register(disposable, browser)
        init()
    }

    fun load(file: File) = browser.loadURL(file.toURI().toString() + "?t=" + System.currentTimeMillis())

    override fun createCenterPanel(): JComponent = browser.component.apply { preferredSize = Dimension(JBUI.scale(1000), JBUI.scale(760)) }

    override fun createActions() = arrayOf(okAction)
}
