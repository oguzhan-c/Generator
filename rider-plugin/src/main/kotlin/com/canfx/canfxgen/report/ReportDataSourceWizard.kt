// ReportDataSourceWizard.kt: veri kaynağı sihirbazı: Excel / JSON / SQL kaynağının kayıt kodu (Program.cs) ve raporun kaynağı.
package com.canfx.canfxgen.report

import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.FormBuilder
import com.intellij.util.ui.JBUI
import javax.swing.JComponent

/**
 * Veri kaynağı sihirbazı (DevExpress'teki Data Source Wizard): tür (Excel dosyası, JSON dosyası / adresi, SQL bağlantı
 * adıyla) ve ayarlar; sonuç <c>AddCanReporting()</c> zincirine eklenecek C# satırı (panoya kopyalanır) ve raporun
 * <c>dataSource</c>'u. Bağlantı dizesi koda yazılmaz: <c>AddConnectionStrings</c> ile yapılandırmadan okunur.
 */
internal class ReportDataSourceWizard(project: Project) : DialogWrapper(project) {
    private val kind = ComboBox(arrayOf("Excel file", "JSON file", "JSON over HTTP", "SQL (named connection)"))
    private val name = JBTextField("veriler")
    private val location = JBTextField()
    private val sheet = JBTextField()
    private val sql = JBTextArea(4, 50)
    private val preview = JBTextArea(5, 70).apply { isEditable = false; font = java.awt.Font(java.awt.Font.MONOSPACED, java.awt.Font.PLAIN, JBUI.scale(12)) }

    init {
        title = "Data Source Wizard"
        val update = { preview.text = code() }
        kind.addActionListener { update() }
        listOf(name, location, sheet).forEach { it.document.addDocumentListener(object : com.intellij.ui.DocumentAdapter() { override fun textChanged(e: javax.swing.event.DocumentEvent) = update() }) }
        sql.document.addDocumentListener(object : com.intellij.ui.DocumentAdapter() { override fun textChanged(e: javax.swing.event.DocumentEvent) = update() })
        init()
        update()
    }

    val sourceName: String get() = name.text.trim()

    override fun createCenterPanel(): JComponent = FormBuilder.createFormBuilder()
        .addLabeledComponent("Kind:", kind)
        .addLabeledComponent("Source name:", name)
        .addLabeledComponent("File path / URL / connection name:", location)
        .addLabeledComponent("Excel sheet / JSON rows path:", sheet)
        .addLabeledComponent("SQL query (parameters as @name):", javax.swing.JScrollPane(sql))
        .addLabeledComponent("Registration code:", javax.swing.JScrollPane(preview))
        .panel

    private fun quote(text: String) = "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    /** Kayıt kodu. */
    fun code(): String {
        val n = quote(sourceName.ifEmpty { "veriler" })
        val where = location.text.trim()
        val extra = sheet.text.trim()
        return when (kind.selectedIndex) {
            0 -> ".AddExcelFile($n, ${quote(where)}${if (extra.isEmpty()) "" else ", sheet: ${quote(extra)}"})"
            1 -> ".AddJsonFile($n, alanlar, ${quote(where)}${if (extra.isEmpty()) "" else ", rowsPath: ${quote(extra)}"})"
            2 -> ".AddJsonHttp($n, alanlar, sp => sp.GetRequiredService<IHttpClientFactory>().CreateClient(), ctx => ${quote(where)}${if (extra.isEmpty()) "" else ", rowsPath: ${quote(extra)}"})"
            else -> ".AddConnectionStrings(ad => builder.Configuration.GetConnectionString(ad))\n" +
                ".AddSqlSource($n, alanlar, SqlClientFactory.Instance, ${quote(where)}, ${quote(sql.text.trim())})"
        }
    }
}
