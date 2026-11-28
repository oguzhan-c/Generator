// ReportFormatDialog.kt: biçim dizesi düzenleyicisi (DevExpress'teki Format String Editor): kategori, hazır biçimler, örnek.
package com.canfx.canfxgen.report

import com.intellij.openapi.ui.DialogWrapper
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.GridLayout
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import javax.swing.DefaultListModel
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.ListSelectionModel

/**
 * .NET biçim dizesi seçimi: solda kategori (Number, Currency, Percent, Date, Time, Custom), ortada hazır biçimler ve
 * örnekleri, altta biçim kutusu ve örnek değer (Türkçe kültürle, yaklaşık; asıl biçimleme sunucuda .NET ile).
 * OK ile [result] (boş: biçim yok).
 */
internal class ReportFormatDialog(current: String) : DialogWrapper(true) {
    private val categories = linkedMapOf(
        "General" to listOf(""),
        "Number" to listOf("N0", "N2", "N4", "F0", "F2", "#,##0.00", "0.##"),
        "Currency" to listOf("C0", "C2", "#,##0.00 ₺"),
        "Percent" to listOf("P0", "P1", "P2", "0.0%"),
        "Date" to listOf("d", "D", "dd.MM.yyyy", "dd MMMM yyyy", "MMMM yyyy", "yyyy-MM-dd", "dd.MM.yyyy HH:mm", "dddd"),
        "Time" to listOf("t", "T", "HH:mm", "HH:mm:ss"),
        "Custom" to emptyList(),
    )
    private val categoryModel = DefaultListModel<String>().apply { categories.keys.forEach { addElement(it) } }
    private val categoryList = JBList(categoryModel).apply { selectionMode = ListSelectionModel.SINGLE_SELECTION }
    private val presetModel = DefaultListModel<String>()
    private val presetList = JBList(presetModel).apply { selectionMode = ListSelectionModel.SINGLE_SELECTION }
    private val input = JBTextField(current)
    private val sample = JBLabel(" ")

    val result: String get() = input.text.trim()

    init {
        title = "Format String"
        categoryList.addListSelectionListener {
            if (it.valueIsAdjusting) return@addListSelectionListener
            presetModel.clear()
            categories[categoryList.selectedValue].orEmpty().forEach { format -> presetModel.addElement(format) }
        }
        presetList.addListSelectionListener {
            if (!it.valueIsAdjusting) presetList.selectedValue?.let { format -> input.text = format }
        }
        presetList.cellRenderer = object : com.intellij.ui.ColoredListCellRenderer<String>() {
            override fun customizeCellRenderer(list: javax.swing.JList<out String>, value: String?, index: Int, selected: Boolean, hasFocus: Boolean) {
                val format = value ?: return
                append(format.ifEmpty { "(none)" })
                append("   " + preview(format), com.intellij.ui.SimpleTextAttributes.GRAYED_ATTRIBUTES)
            }
        }
        input.document.addDocumentListener(object : com.intellij.ui.DocumentAdapter() {
            override fun textChanged(e: javax.swing.event.DocumentEvent) {
                sample.text = "Sample: " + preview(input.text.trim())
            }
        })
        val start = categories.entries.firstOrNull { (_, list) -> current.isNotEmpty() && current in list }?.key ?: if (current.isEmpty()) "General" else "Custom"
        categoryList.setSelectedValue(start, true)
        sample.text = "Sample: " + preview(current)
        init()
    }

    override fun createCenterPanel(): JComponent = JPanel(BorderLayout(JBUI.scale(8), JBUI.scale(8))).apply {
        preferredSize = Dimension(JBUI.scale(520), JBUI.scale(320))
        add(JPanel(GridLayout(1, 2, JBUI.scale(8), 0)).apply {
            add(JBScrollPane(categoryList))
            add(JBScrollPane(presetList))
        }, BorderLayout.CENTER)
        add(JPanel(BorderLayout(0, JBUI.scale(4))).apply {
            add(JPanel(BorderLayout(JBUI.scale(6), 0)).apply {
                add(JBLabel("Format:"), BorderLayout.WEST)
                add(input, BorderLayout.CENTER)
            }, BorderLayout.NORTH)
            add(sample, BorderLayout.CENTER)
            add(JBLabel("<html><small>.NET format strings: N2 number, C2 currency, P0 percent, dd.MM.yyyy date. " +
                "In a text you can also format one part: {[amount]:N2}.</small></html>"), BorderLayout.SOUTH)
        }, BorderLayout.SOUTH)
    }

    override fun getPreferredFocusedComponent(): JComponent = input

    companion object {
        private val turkish = Locale.forLanguageTag("tr-TR")
        private val number = BigDecimal("1234.5678")

        /** Örnek: sayı biçimleri 1234,5678 ile, tarih / saat biçimleri bugünle (yaklaşık .NET karşılıkları). */
        fun preview(format: String): String = try {
            when {
                format.isEmpty() -> "1234,5678"
                Regex("[NnFf]\\d*").matches(format) -> fixed(format.drop(1).toIntOrNull() ?: 2, grouping = format[0] in "Nn")
                Regex("[Cc]\\d*").matches(format) -> fixed(format.drop(1).toIntOrNull() ?: 2, grouping = true) + " ₺"
                Regex("[Pp]\\d*").matches(format) -> "%" + fixed(format.drop(1).toIntOrNull() ?: 2, grouping = true, value = number.divide(BigDecimal(100)))
                format.any { it == '#' || it == '0' } && format.none { it.isLetter() && it != 'E' } -> DecimalFormat(format.replace("₺", "'₺'"), DecimalFormatSymbols(turkish)).format(number)
                else -> date(format)
            }
        } catch (e: Exception) {
            "?"
        }

        private fun fixed(digits: Int, grouping: Boolean, value: BigDecimal = number): String {
            val pattern = (if (grouping) "#,##0" else "0") + if (digits > 0) "." + "0".repeat(digits) else ""
            return DecimalFormat(pattern, DecimalFormatSymbols(turkish)).format(value.setScale(digits, RoundingMode.HALF_UP))
        }

        private fun date(format: String): String {
            val pattern = when (format) {
                "d" -> "dd.MM.yyyy"
                "D" -> "d MMMM yyyy EEEE"
                "t" -> "HH:mm"
                "T" -> "HH:mm:ss"
                else -> format.replace("dddd", "EEEE").replace("ddd", "EEE").replace("tt", "a").replace("fff", "SSS")
            }
            return SimpleDateFormat(pattern, turkish).format(Calendar.getInstance().time)
        }
    }
}
