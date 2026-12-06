// ReportWebDesigner.kt: .cfxreport tasarımcısının tarayıcı (JCEF) sürümü. Arayüz, resources/canfx-designer altındaki
// HTML / CSS / JS dosyalarıdır (kaynağı: Reporting/clients/reporting-designer); bu dosya yalnızca köprüdür:
// belge metni ↔ tasarımcı, alanlar / denetim / önizleme / dışa aktarma ↔ canfxgen.
package com.canfx.canfxgen.report

import com.canfx.canfxgen.CanGenRunner
import com.canfx.canfxgen.Json
import com.canfx.canfxgen.arr
import com.canfx.canfxgen.obj
import com.canfx.canfxgen.str
import com.intellij.DynamicBundle
import com.intellij.ide.BrowserUtil
import com.intellij.ide.ui.LafManagerListener
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.AnActionEvent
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
import com.intellij.openapi.keymap.KeymapUtil
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.UserDataHolderBase
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.ui.JBColor
import com.intellij.ui.jcef.JBCefApp
import com.intellij.ui.jcef.JBCefBrowser
import com.intellij.ui.jcef.JBCefBrowserBase
import com.intellij.ui.jcef.JBCefJSQuery
import com.intellij.util.Alarm
import java.awt.BorderLayout
import java.beans.PropertyChangeListener
import java.io.File
import javax.swing.JComponent
import javax.swing.JPanel

/** `.cfxreport` dosyaları tarayıcı tabanlı tasarımcıda açılır (JCEF varsa); klasik tasarımcı yan sekmede kalır. */
class ReportWebEditorProvider : FileEditorProvider, DumbAware {
    override fun accept(project: Project, file: VirtualFile): Boolean =
        file.name.endsWith(".cfxreport", ignoreCase = true) && JBCefApp.isSupported()

    override fun acceptRequiresReadAction(): Boolean = false

    override fun createEditor(project: Project, file: VirtualFile): FileEditor = ReportWebDesignerEditor(project, file)

    override fun getEditorTypeId(): String = "canfx-report-web-designer"

    override fun getPolicy(): FileEditorPolicy = FileEditorPolicy.HIDE_DEFAULT_EDITOR
}

/** Tasarımcı sekmesi. Değişiklikler dosyanın belgesine yazılır: IDE'nin geri al / yinele geçmişi ve kaydetmesi geçerlidir. */
class ReportWebDesignerEditor(project: Project, private val file: VirtualFile) : UserDataHolderBase(), FileEditor, DocumentReferenceProvider {
    private val document: Document = FileDocumentManager.getInstance().getDocument(file) ?: error("No document for ${file.path}")
    private val panel = ReportWebDesignerPanel(project, file, document, this)

    override fun getComponent(): JComponent = panel

    override fun getPreferredFocusedComponent(): JComponent = panel.focusTarget

    override fun getName(): String = "Designer"

    override fun setState(state: FileEditorState) = Unit

    override fun isModified(): Boolean = false

    override fun isValid(): Boolean = file.isValid

    override fun addPropertyChangeListener(listener: PropertyChangeListener) = Unit

    override fun removePropertyChangeListener(listener: PropertyChangeListener) = Unit

    override fun getFile(): VirtualFile = file

    override fun getDocumentReferences(): Collection<DocumentReference> = listOf(DocumentReferenceManager.getInstance().create(document))

    override fun dispose() = Unit
}

/**
 * Tarayıcı paneli ve köprü. Tasarımcı (JS) iletileri JSON olarak yollar: ready, change, save, export, request, auto, preview.
 * Buradan tasarımcıya `window.canfxDesigner` üzerinden gidilir: setReport, setSources, setStatus, setTheme.
 */
internal class ReportWebDesignerPanel(
    private val project: Project,
    private val file: VirtualFile,
    private val document: Document,
    owner: Disposable,
) : JPanel(BorderLayout()) {
    private val browser = JBCefBrowser()
    private val browserBase: JBCefBrowserBase = browser
    private val query = JBCefJSQuery.create(browserBase)
    private val validation = Alarm(Alarm.ThreadToUse.POOLED_THREAD, owner)
    private var writing = false
    private var ready = false
    private var preview: ReportPreviewDialog? = null

    val focusTarget: JComponent get() = browser.component

    private val directory: String get() = file.parent?.path ?: project.basePath ?: "."

    /** Mesajların dili: IDE'nin dili (canfxgen --lang). */
    private val language: String get() = DynamicBundle.getLocale().language.ifEmpty { "en" }

    init {
        Disposer.register(owner, browser)
        Disposer.register(browser, query)
        query.addHandler { payload ->
            onMessage(payload)
            null
        }
        add(browser.component, BorderLayout.CENTER)

        // Geri al / yinele: IDE bu kısayolları tarayıcının metin geçmişine yollar; burada tasarımcının geçmişine çevrilir.
        shortcut("\$Undo", "window.canfxDesigner.undo();", owner)
        shortcut("\$Redo", "window.canfxDesigner.redo();", owner)

        // Dosya başka yerden değişirse (IDE'de geri al, Klasik sekme, elle düzenleme) tasarımcı yeniden yüklenir.
        document.addDocumentListener(object : DocumentListener {
            override fun documentChanged(event: DocumentEvent) {
                if (!writing) later { pushReport() }
            }
        }, owner)
        ApplicationManager.getApplication().messageBus.connect(owner).subscribe(LafManagerListener.TOPIC, LafManagerListener { later { pushTheme() } })

        browser.loadHTML(page())
    }

    /** IDE eyleminin kısayolunu (tuş haritasından) bu panelde tasarımcının komutuna bağlar. */
    private fun shortcut(actionId: String, script: String, owner: Disposable) {
        object : DumbAwareAction() {
            override fun actionPerformed(e: AnActionEvent) {
                if (ready) js(script)
            }
        }.registerCustomShortcutSet(KeymapUtil.getActiveKeymapShortcuts(actionId), browser.component, owner)
    }

    // ------------------------------------------------------------------ sayfa

    private fun resource(name: String): String =
        ReportWebDesignerPanel::class.java.getResourceAsStream("/canfx-designer/$name")?.use { it.readBytes().toString(Charsets.UTF_8) }
            ?: error("Missing designer resource: $name")

    /** Eklentiyle gelmeyebilen kaynak (şablon galerisi): yoksa boş. */
    private fun optionalResource(name: String): String =
        ReportWebDesignerPanel::class.java.getResourceAsStream("/canfx-designer/$name")?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""

    /**
     * Tasarımcının arayüz dili: `-Dcanfx.designer.locale=tr|en` verilmişse o; yoksa IDE'nin dili, IDE İngilizceyse sistemin dili.
     * Çevirisi olmayan dilde arayüz İngilizce kalır (i18n.js).
     */
    private fun locale(): String {
        val forced = System.getProperty("canfx.designer.locale")?.trim().orEmpty()
        val language = forced.ifEmpty { com.intellij.DynamicBundle.getLocale().language.takeIf { it != "en" } ?: java.util.Locale.getDefault().language }
        return language.lowercase().filter { it in 'a'..'z' }.take(2).ifEmpty { "en" }
    }

    /** Tek parça sayfa: stil ve betikler içine gömülür (eklenti arşivinden dosya yolu verilemez). */
    private fun page(): String = buildString {
        append("<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\"><style>")
        append("html, body { height: 100%; margin: 0; } #designer { height: 100%; }\n")
        append(resource("canfx.css")).append('\n').append(resource("designer.css"))
        append("</style></head><body><div id=\"designer\"></div><script>")
        append(resource("icons.js"))
        append("</script><script>")
        append(optionalResource("templates.js"))
        append("</script><script>")
        append(optionalResource("i18n.js"))
        append("</script><script>")
        append(resource("designer.js"))
        append("</script><script>")
        append("(function () {\n")
        append("  function post(message) { ").append(query.inject("JSON.stringify(message)")).append(" }\n")
        append("  window.canfxDesigner = CanFxDesigner.mount(document.getElementById('designer'), {\n")
        append("    report: {}, theme: '").append(theme()).append("', themeToggle: false, locale: '").append(locale()).append("',\n")
        append("    exportFormats: ['Pdf', 'Html', 'Xlsx', 'Docx', 'Xls', 'Rtf', 'Text', 'Csv'],\n")
        append("    onChange: function (json) { post({ type: 'change', json: json }); },\n")
        append("    onSave: function (json) { post({ type: 'save', json: json }); },\n")
        append("    onExport: function (format) { post({ type: 'export', format: format }); },\n")
        append("    onRequest: function (name) { post({ type: 'request', name: name }); },\n")
        append("    onAuto: function (message) { message.type = 'auto'; post(message); },\n")
        append("    onPreview: function (message) { post({ type: 'preview', id: message.id }); }\n")
        append("  });\n")
        append("  post({ type: 'ready' });\n")
        append("})();")
        append("</script></body></html>")
    }

    private fun theme(): String = if (JBColor.isBright()) "light" else "dark"

    /** Metni JavaScript'e güvenle gömmek için JSON metin değeri. */
    private fun quote(text: String): String = ReportJson.write(text).trim()

    private fun js(code: String) {
        browser.cefBrowser.executeJavaScript(code, browser.cefBrowser.url, 0)
    }

    private fun later(action: () -> Unit) {
        ApplicationManager.getApplication().invokeLater({ action() }, { project.isDisposed })
    }

    // ------------------------------------------------------------------ tasarımcıdan gelen iletiler (CEF iş parçacığında)

    private fun onMessage(payload: String) {
        val message = runCatching { Json.parse(payload).obj() }.getOrNull() ?: return
        when (message.str("type")) {
            "ready" -> later {
                ready = true
                pushTheme()
                pushReport()
                loadSources()
                loadFunctions()
                scheduleValidate()
            }
            "change" -> message.str("json")?.let { text -> later { write(text) } }
            "save" -> later {
                message.str("json")?.let { write(it) }
                save()
                status("Saved")
            }
            "export" -> message.str("format")?.let { format -> later { export(format) } }
            "request" -> later { request(message.str("name") ?: "") }
            "auto" -> later { auto(message) }
            "preview" -> later { previewInPage(message) }
        }
    }

    // ------------------------------------------------------------------ tasarımcıya gidenler

    private fun pushReport() {
        if (!ready) return
        js("try { window.canfxDesigner.setReport(${quote(document.text)}); } catch (e) { window.canfxDesigner.setStatus('The file is not valid JSON: ' + e.message); }")
    }

    private fun pushTheme() {
        if (ready) js("window.canfxDesigner.setTheme('${theme()}');")
    }

    private fun status(text: String) {
        if (ready) js("window.canfxDesigner.setStatus(${quote(text)});")
    }

    // ------------------------------------------------------------------ belge

    /** Tasarımcının metnini dosyaya yazar: tek geri alınabilir adım. */
    private fun write(text: String) {
        if (text == document.text) return
        writing = true
        try {
            WriteCommandAction.runWriteCommandAction(project, "Report Designer", "canfx.report.designer", { document.setText(text) })
        } finally {
            writing = false
        }
        scheduleValidate()
    }

    private fun save() {
        ApplicationManager.getApplication().runWriteAction { FileDocumentManager.getInstance().saveDocument(document) }
    }

    // ------------------------------------------------------------------ canfxgen

    /** Veri kaynakları ve alanları (canfxgen report schema): tasarımcının Fields sekmesi. */
    private fun loadSources() {
        ApplicationManager.getApplication().executeOnPooledThread {
            val result = CanGenRunner.run(directory, "report", "schema", "--lang", language)
            val sources = ReportJson.write(result.json["sources"].arr()).trim()
            later {
                if (ready) js("window.canfxDesigner.setSources($sources);")
                if (!result.ok) status(result.error ?: "canfxgen report schema failed")
            }
        }
    }

    /** İfade fonksiyonları (canfxgen report functions): ifade düzenleyicinin listesi. Alınamazsa tasarımcının yerleşik listesi kalır. */
    private fun loadFunctions() {
        ApplicationManager.getApplication().executeOnPooledThread {
            val result = CanGenRunner.run(directory, "report", "functions", "--lang", language)
            if (!result.ok) return@executeOnPooledThread
            val functions = ReportJson.write(result.json["functions"].arr()).trim()
            later { if (ready) js("window.canfxDesigner.setFunctions($functions);") }
        }
    }

    /** Değişiklikten kısa süre sonra denetler (çalışma zamanıyla aynı motor: canfxgen report validate). */
    private fun scheduleValidate() {
        save()
        validation.cancelAllRequests()
        validation.addRequest({
            val result = CanGenRunner.run(directory, "report", "validate", file.path, "--lang", language)
            val errors = result.json["errors"].arr().mapNotNull { it as? String }
            val text = when {
                !result.ok -> result.error ?: "canfxgen report validate failed"
                result.json["valid"] == true -> "No errors"
                errors.size == 1 -> errors[0]
                errors.isEmpty() -> "The report is not valid"
                else -> "${errors.size} errors: ${errors[0]}"
            }
            later { status(text) }
        }, 600)
    }

    /** Sahte veriyle üretir (canfxgen report preview). inIde: HTML önizlemesi IDE içinde açılır; diğerleri sistemin uygulamasıyla. */
    private fun render(format: String, inIde: Boolean) {
        save()
        status("Preparing $format…")
        val output = File(System.getProperty("java.io.tmpdir"), "canfx-report-preview/${file.nameWithoutExtension}.$format")
        ApplicationManager.getApplication().executeOnPooledThread {
            val result = CanGenRunner.run(directory, "report", "preview", file.path, "--format", format, "--output", output.path, "--lang", language, "--download-fonts")
            later {
                if (!result.ok) {
                    status(result.error ?: "canfxgen report preview failed")
                    return@later
                }
                val pages = (result.json["pages"] as? Number)?.toInt() ?: 0
                val rows = (result.json["rows"] as? Number)?.toInt() ?: 0
                status("$pages page(s), $rows fake row(s)")
                if (inIde && format == "html") {
                    val dialog = preview?.takeIf { it.isShowing } ?: ReportPreviewDialog(project, file.nameWithoutExtension).also { preview = it; it.show() }
                    dialog.load(output)
                } else {
                    BrowserUtil.browse(output)
                }
            }
        }
    }

    /** Önizleme sekmesi: sahte veriyle HTML üretir (canfxgen report preview) ve tasarımcının içinde gösterir. */
    private fun previewInPage(message: Map<String, Any?>) {
        save()
        val output = File(System.getProperty("java.io.tmpdir"), "canfx-report-preview/${file.nameWithoutExtension}.html")
        ApplicationManager.getApplication().executeOnPooledThread {
            val result = CanGenRunner.run(directory, "report", "preview", file.path, "--format", "html", "--output", output.path, "--lang", language, "--download-fonts")
            val html = if (result.ok) runCatching { output.readText(Charsets.UTF_8) }.getOrNull() else null
            val pages = (result.json["pages"] as? Number)?.toInt() ?: 0
            val rows = (result.json["rows"] as? Number)?.toInt() ?: 0
            val reply = linkedMapOf(
                "id" to message["id"],
                "ok" to (html != null),
                "error" to (result.error ?: if (html == null) "The preview file could not be read." else null),
                "html" to html,
                "info" to "$pages page(s), $rows fake row(s)",
            )
            val json = ReportJson.write(reply).trim()
            later { if (ready) js("window.canfxDesigner.previewResult($json);") }
        }
    }

    private fun names(value: Any?): List<String> = value.arr().mapNotNull { it as? String }

    /** Sihirbaz: şemadan otomatik rapor (canfxgen report auto --print). Yanıt tasarımcıya autoResult ile döner. */
    private fun auto(message: Map<String, Any?>) {
        val arguments = buildList {
            addAll(listOf("report", "auto", file.nameWithoutExtension, "--print", "--lang", language))
            message.str("source")?.takeIf { it.isNotBlank() }?.let { addAll(listOf("--source", it)) }
            names(message["fields"]).takeIf { it.isNotEmpty() }?.let { addAll(listOf("--fields", it.joinToString(","))) }
            names(message["groups"]).takeIf { it.isNotEmpty() }?.let { addAll(listOf("--groups", it.joinToString(","))) }
            message.str("title")?.takeIf { it.isNotBlank() }?.let { addAll(listOf("--title", it)) }
            message.str("orientation")?.takeIf { it == "portrait" || it == "landscape" }?.let { addAll(listOf("--orientation", it)) }
            if (message["totals"] == false) add("--no-totals")
        }
        ApplicationManager.getApplication().executeOnPooledThread {
            val result = CanGenRunner.run(directory, *arguments.toTypedArray())
            val reply = linkedMapOf(
                "id" to message["id"],
                "purpose" to message.str("purpose"),
                "ok" to result.ok,
                "error" to result.error,
                "layout" to result.json["layout"],
                "report" to result.json["report"],
            )
            val json = ReportJson.write(reply).trim()
            later { if (ready) js("window.canfxDesigner.autoResult($json);") }
        }
    }

    private fun export(format: String) {
        val extension = when (format) {
            "Pdf" -> "pdf"
            "Html" -> "html"
            "Xlsx" -> "xlsx"
            "Docx" -> "docx"
            "Xls" -> "xls"
            "Rtf" -> "rtf"
            "Text" -> "txt"
            "Csv" -> "csv"
            else -> return
        }
        render(extension, inIde = false)
    }

    private fun request(name: String) {
        when (name) {
            "preview" -> render("html", inIde = true)
            "validate" -> scheduleValidate()
            else -> status("This tool is in the Classic Designer tab for now.")
        }
    }
}
