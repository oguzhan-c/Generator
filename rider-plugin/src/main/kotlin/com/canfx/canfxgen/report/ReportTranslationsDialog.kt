// ReportTranslationsDialog.kt: rapor içeriğinin çevirileri (FastReport'taki Localization): satırda metin, sütunda dil.
package com.canfx.canfxgen.report

import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.Messages
import com.intellij.ui.ToolbarDecorator
import com.intellij.ui.table.JBTable
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.Dimension
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.table.AbstractTableModel

/**
 * Translations: ilk sütun rapordaki metin (anahtar: şablonun tamamı, ör. `Toplam: {Sum([tutar])}`), diğer sütunlar
 * diller. Boş bırakılan çeviri yazılmaz (metin olduğu gibi basılır). Dil eklemek: "+", silmek: "−" (seçili sütun).
 */
internal class ReportTranslationsDialog(
    project: Project,
    private val texts: List<String>,
    translations: Map<String, Any?>,
    culture: String?,
) : DialogWrapper(project) {
    private val languages: MutableList<String> = translations.keys.toMutableList()
    private val byLanguage: MutableMap<String, MutableMap<String, String>> = LinkedHashMap<String, MutableMap<String, String>>().apply {
        translations.forEach { (language, map) ->
            put(language, LinkedHashMap<String, String>().also { target -> map.mutableObj()?.forEach { (k, v) -> if (v is String) target[k] = v } })
        }
    }

    /** Raporda artık olmayan metinlerin çevirileri de korunur (satır olarak sonda, gri değil ama işaretli). */
    private val rows: List<String> = (texts + byLanguage.values.flatMap { it.keys }).distinct()

    private val tableModel = object : AbstractTableModel() {
        override fun getRowCount() = rows.size
        override fun getColumnCount() = languages.size + 1
        override fun getColumnName(column: Int) = if (column == 0) "Text (${culture ?: "report language"})" else languages[column - 1]
        override fun isCellEditable(row: Int, column: Int) = column > 0
        override fun getValueAt(row: Int, column: Int): Any {
            val text = rows[row]
            if (column == 0) return if (text in texts) text else "$text   (not in report)"
            return byLanguage[languages[column - 1]]?.get(text) ?: ""
        }

        override fun setValueAt(value: Any?, row: Int, column: Int) {
            val map = byLanguage.getOrPut(languages[column - 1]) { LinkedHashMap() }
            val translated = value?.toString() ?: ""
            if (translated.isBlank()) map.remove(rows[row]) else map[rows[row]] = translated
            fireTableCellUpdated(row, column)
        }
    }

    private val table = JBTable(tableModel).apply {
        putClientProperty("terminateEditOnFocusLost", true)
        setShowGrid(true)
    }

    /** OK sonrası: dil → (metin → çeviri); boş diller yazılmaz. */
    val result: MutableMap<String, Any?>
        get() = LinkedHashMap<String, Any?>().apply {
            for (language in languages) {
                val map = byLanguage[language].orEmpty().filterValues { it.isNotBlank() }
                if (map.isNotEmpty()) put(language, LinkedHashMap<String, Any?>(map))
            }
        }

    init {
        title = "Translations"
        init()
    }

    private fun addLanguage() {
        val language = Messages.showInputDialog(contentPanel, "Language (e.g. en, de, en-GB):", "Add Language", null, "en", null)?.trim() ?: return
        if (language.isEmpty() || languages.any { it.equals(language, ignoreCase = true) }) return
        languages.add(language)
        byLanguage.getOrPut(language) { LinkedHashMap() }
        tableModel.fireTableStructureChanged()
    }

    private fun removeLanguage() {
        val column = table.selectedColumn
        if (column < 1) return
        val language = languages[column - 1]
        if (Messages.showYesNoDialog(contentPanel, "Remove the '$language' translations?", "Remove Language", null) != Messages.YES) return
        languages.removeAt(column - 1)
        byLanguage.remove(language)
        tableModel.fireTableStructureChanged()
    }

    override fun createCenterPanel(): JComponent = JPanel(BorderLayout()).apply {
        add(ToolbarDecorator.createDecorator(table)
            .setAddAction { addLanguage() }
            .setRemoveAction { removeLanguage() }
            .disableUpDownActions()
            .createPanel(), BorderLayout.CENTER)
        add(com.intellij.ui.components.JBLabel("Keep the expressions in braces: \"Total: {Sum([amount])}\" → \"Toplam: {Sum([amount])}\"").apply {
            border = JBUI.Borders.emptyTop(6)
        }, BorderLayout.SOUTH)
        preferredSize = Dimension(JBUI.scale(760), JBUI.scale(420))
    }

    companion object {
        /** Çevrilebilir metinler (Core'daki `TranslatableTexts` ile aynı kapsam). */
        fun texts(model: ReportModel): List<String> {
            val result = LinkedHashSet<String>()
            fun add(text: String?) {
                // Yalnızca ifadeden oluşan metin ({[alan]}) çevrilmez: sabit metni olmalı.
                if (!text.isNullOrBlank() && text.replace(Regex("""\{[^}]*}"""), "").any { it.isLetter() }) result.add(text)
            }
            add(model.root.text("title"))
            model.bands().forEach { band ->
                ReportModel.items(band.band).mapNotNull { it.mutableObj() }.forEach { item ->
                    when (item.text("type") ?: "text") {
                        "text" -> add(item.text("text"))
                        "table" -> item["rows"].mutableArr().orEmpty().mapNotNull { it.mutableObj() }.forEach { row ->
                            row["cells"].mutableArr().orEmpty().mapNotNull { it.mutableObj() }.forEach { add(it.text("text")) }
                        }
                        "matrix" -> listOf("rows", "columns", "measures").forEach { key ->
                            item[key].mutableArr().orEmpty().mapNotNull { it.mutableObj() }.forEach { add(it.text("caption")) }
                        }
                    }
                }
            }
            model.root["parameters"].mutableArr().orEmpty().mapNotNull { it.mutableObj() }.forEach { parameter ->
                add(parameter.text("caption"))
                add(parameter.text("description"))
                parameter["options"].mutableArr().orEmpty().mapNotNull { it.mutableObj() }.forEach { add(it.text("label")) }
            }
            return result.toList()
        }
    }
}
