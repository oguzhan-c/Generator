// ReportExpressionDialog.kt: Expression Editor (DevExpress'teki gibi): ifade metni, işleç düğmeleri, kategori → öğe → açıklama.
package com.canfx.canfxgen.report

import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Font
import java.awt.GridLayout
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.DefaultListModel
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JList
import javax.swing.JPanel

/** Düzenlenen değerin türü: saf ifade (`[tutar] > 100`) ya da metin şablonu (`Toplam: {Sum([tutar])}`). */
internal enum class ExpressionMode { None, Expression, Template }

/** Fonksiyon bilgisi (canfxgen report functions). */
internal data class FunctionEntry(val name: String, val signature: String, val description: String, val returns: String?)

/** Expression Editor'de bir öğe: görünen ad, eklenecek metin, açıklama. */
private data class ExpressionItem(val label: String, val insert: String, val description: String, val caret: Int = insert.length)

/**
 * İfade düzenleyici. Üstte ifade; ortada işleç düğmeleri; altta üç sütun: kategori (Fields, Functions, Aggregates,
 * Page, Operators, Parameters, Constants), öğeler ve seçili öğenin açıklaması. Öğeye çift tık imlecin yerine ekler.
 * Şablon kipinde süslü parantez dışına eklenen ifade kendiliğinden `{...}` içine alınır.
 */
internal class ReportExpressionDialog(
    project: Project,
    title: String,
    initial: String,
    private val mode: ExpressionMode,
    fields: List<FieldInfo>,
    calculated: List<String>,
    parameters: List<String>,
    functions: List<FunctionEntry>,
) : DialogWrapper(project) {
    private val text = JBTextArea(initial, 5, 60).apply {
        font = Font(Font.MONOSPACED, Font.PLAIN, JBUI.scale(13))
        lineWrap = true
        wrapStyleWord = true
    }

    private val categories: LinkedHashMap<String, List<ExpressionItem>> = linkedMapOf(
        "Fields" to fields.map { ExpressionItem("${it.name}  (${it.type})", "[${it.name}]", it.caption ?: it.name) } +
            calculated.map { ExpressionItem("$it  (calculated)", "[$it]", "Calculated field") },
        "Functions" to functions.sortedBy { it.name }.map { f ->
            val call = f.name + "()"
            ExpressionItem(f.signature, call, f.description + (f.returns?.let { "\nReturns: $it" } ?: ""), caret = call.length - 1)
        },
        "Aggregates" to listOf(
            ExpressionItem("Sum(x)", "Sum()", "Total of the rows in scope (group footer: the group, report footer: all rows).", 4),
            ExpressionItem("Avg(x)", "Avg()", "Average of the rows in scope.", 4),
            ExpressionItem("Count()", "Count()", "Number of rows in scope."),
            ExpressionItem("Count(x)", "Count()", "Number of non-empty values in scope.", 6),
            ExpressionItem("CountDistinct(x)", "CountDistinct()", "Number of different values in scope.", 14),
            ExpressionItem("Min(x)", "Min()", "Smallest value in scope.", 4),
            ExpressionItem("Max(x)", "Max()", "Largest value in scope.", 4),
            ExpressionItem("RowNumber()", "RowNumber()", "Position of the detail row in its group (from 1). Even rows: RowNumber() % 2 = 0"),
            ExpressionItem("RunningSum(x[, 'Report'])", "RunningSum()", "Running total from the start of the group ('Group', default) or the report ('Report') up to this row.", 11),
            ExpressionItem("RunningCount([scope])", "RunningCount()", "Running row count ('Group' or 'Report')."),
            ExpressionItem("RunningAvg(x[, scope])", "RunningAvg()", "Running average.", 11),
            ExpressionItem("RunningMin(x[, scope])", "RunningMin()", "Smallest value so far.", 11),
            ExpressionItem("RunningMax(x[, scope])", "RunningMax()", "Largest value so far.", 11),
            ExpressionItem("PercentOfTotal(x[, scope])", "PercentOfTotal()", "x divided by the total of the group or report; format with {...:P0}.", 15),
        ),
        "Formats" to listOf(
            ExpressionItem("{expr:format}", ":N2}", "Format one part of a text: Total {Sum([amount]):N2}, {[orderDate]:dd.MM.yyyy}."),
            ExpressionItem("[field!format]", "!", "Formatted field inside an expression: [orderDate!dd.MM.yyyy] (gives text)."),
            ExpressionItem("FormatString(pattern, ...)", "FormatString('{0}: {1:N2}', )", "Places values into a .NET pattern with the report's culture.", 28),
        ),
        "Page" to listOf(
            ExpressionItem("PageNumber()", "PageNumber()", "Current page number (page header / footer and text items)."),
            ExpressionItem("TotalPages()", "TotalPages()", "Number of pages of the document."),
        ),
        "Operators" to listOf(
            ExpressionItem("+  -  *  /  %", " + ", "Arithmetic; + also joins text."),
            ExpressionItem("=  <>  <  <=  >  >=", " = ", "Comparison."),
            ExpressionItem("and", " and ", "Both conditions are true."),
            ExpressionItem("or", " or ", "One of the conditions is true."),
            ExpressionItem("not", "not ", "Negates a condition."),
            ExpressionItem("in (a, b, ...)", " in ()", "Value is one of the list; with a multi-value parameter: [x] in (?param).", 5),
            ExpressionItem("not in (a, b, ...)", " not in ()", "Value is none of the list.", 9),
            ExpressionItem("between (low, high)", " between (, )", "Value is between low and high (inclusive).", 10),
        ),
        "Parameters" to parameters.map { ExpressionItem("?$it", "?$it", "Report parameter (filled when the report runs).") },
        "Constants" to listOf(
            ExpressionItem("true", "true", "Boolean true."),
            ExpressionItem("false", "false", "Boolean false."),
            ExpressionItem("null", "null", "Empty value."),
            ExpressionItem("'text'", "''", "Text constant in single quotes.", 1),
            ExpressionItem("'2025-01-31'", "'2025-01-31'", "Dates are written as text and compared as dates."),
        ),
    )

    private val categoryList = JBList(categories.keys.toList())
    private val search = com.intellij.ui.SearchTextField(false)
    private val status = com.intellij.ui.components.JBLabel(" ")
    private val itemModel = DefaultListModel<ExpressionItem>()
    private val itemList = JBList(itemModel)
    private val description = JBTextArea(4, 30).apply {
        isEditable = false
        lineWrap = true
        wrapStyleWord = true
        isOpaque = false
    }

    /** Sonuç (Tamam'a basıldıysa). */
    val result: String get() = text.text

    init {
        this.title = title
        categoryList.addListSelectionListener { showItems() }
        itemList.cellRenderer = object : ColoredListCellRenderer<ExpressionItem>() {
            override fun customizeCellRenderer(list: JList<out ExpressionItem>, value: ExpressionItem?, index: Int, selected: Boolean, hasFocus: Boolean) {
                value?.let { append(it.label, SimpleTextAttributes.REGULAR_ATTRIBUTES) }
            }
        }
        itemList.addListSelectionListener { description.text = itemList.selectedValue?.description ?: "" }
        itemList.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (e.clickCount == 2) itemList.selectedValue?.let { insert(it) }
            }
        })
        search.addDocumentListener(object : com.intellij.ui.DocumentAdapter() {
            override fun textChanged(e: javax.swing.event.DocumentEvent) = showItems()
        })
        text.document.addDocumentListener(object : com.intellij.ui.DocumentAdapter() {
            override fun textChanged(e: javax.swing.event.DocumentEvent) = javax.swing.SwingUtilities.invokeLater { highlight() }
        })
        categoryList.selectedIndex = 0
        init()
        highlight()
    }

    /** Arama boşsa seçili kategori; doluysa bütün kategorilerde ada / açıklamaya göre. */
    private fun showItems() {
        itemModel.clear()
        val needle = search.text.trim()
        if (needle.isEmpty()) {
            categories[categoryList.selectedValue]?.forEach(itemModel::addElement)
        } else {
            categories.values.flatten().filter { it.label.contains(needle, ignoreCase = true) || it.description.contains(needle, ignoreCase = true) }.forEach(itemModel::addElement)
        }
        description.text = ""
    }

    /**
     * Renklendirme (vurgulama): alanlar [..], parametreler ?ad, metin sabitleri '..', fonksiyon adları; parantez ve tırnak
     * dengesi durum satırında.
     */
    private fun highlight() {
        val highlighter = text.highlighter
        highlighter.removeAllHighlights()
        val value = text.text
        fun paint(regex: Regex, color: java.awt.Color) {
            val painter = javax.swing.text.DefaultHighlighter.DefaultHighlightPainter(color)
            regex.findAll(value).forEach { runCatching { highlighter.addHighlight(it.range.first, it.range.last + 1, painter) } }
        }
        paint(Regex("""\[[^\]]*]"""), com.intellij.ui.JBColor(java.awt.Color(0xFFF3C4), java.awt.Color(0x5A4A1A)))
        paint(Regex("""\?[A-Za-z_][A-Za-z0-9_]*"""), com.intellij.ui.JBColor(java.awt.Color(0xE9DDFB), java.awt.Color(0x45365F)))
        paint(Regex("""'[^']*'"""), com.intellij.ui.JBColor(java.awt.Color(0xDDF3E4), java.awt.Color(0x24452F)))
        paint(Regex("""\b[A-Z][A-Za-z0-9]*(?=\()"""), com.intellij.ui.JBColor(java.awt.Color(0xDCE8FB), java.awt.Color(0x223A5C)))

        // Denge: tırnak dışındaki parantezler ve köşeli parantezler, tırnak sayısı, şablonda süslü parantezler.
        var round = 0
        var square = 0
        var braces = 0
        var quoted = false
        var problem: String? = null
        for (c in value) {
            if (c == '\'') quoted = !quoted
            if (quoted) continue
            when (c) {
                '(' -> round++
                ')' -> if (--round < 0) problem = problem ?: "Unexpected ')'"
                '[' -> square++
                ']' -> if (--square < 0) problem = problem ?: "Unexpected ']'"
                '{' -> braces++
                '}' -> if (--braces < 0) problem = problem ?: "Unexpected '}'"
            }
        }
        problem = problem ?: when {
            quoted -> "Unclosed quote (')"
            round > 0 -> "Missing ')'"
            square > 0 -> "Missing ']'"
            mode == ExpressionMode.Template && braces > 0 -> "Missing '}'"
            else -> null
        }
        status.text = problem ?: "✓"
        status.foreground = if (problem == null) com.intellij.util.ui.UIUtil.getContextHelpForeground() else com.intellij.ui.JBColor.RED
    }

    /** İmlecin yerine ekler; şablon kipinde ifade parantez dışındaysa {..} içine alır. */
    private fun insert(item: ExpressionItem) {
        val position = text.caretPosition
        val before = text.text.substring(0, position)
        val inside = mode != ExpressionMode.Template || before.count { it == '{' } > before.count { it == '}' }
        val value = if (inside) item.insert else "{" + item.insert.trim() + "}"
        val caret = if (inside) item.caret else 1 + item.caret - (item.insert.length - item.insert.trimStart().length)
        text.insert(value, position)
        text.caretPosition = (position + caret).coerceIn(0, text.text.length)
        text.requestFocusInWindow()
    }

    private fun operator(symbol: String) = JButton(symbol).apply {
        margin = JBUI.insets(2, 6)
        addActionListener {
            insert(ExpressionItem(symbol, if (symbol in setOf("(", ")")) symbol else " $symbol ", ""))
        }
    }

    override fun createCenterPanel(): JComponent {
        val hint = when (mode) {
            ExpressionMode.Template -> "Text with expressions in braces: Total: {Sum([amount])}  ·  fields: [name]  ·  parameters: ?name"
            else -> "Expression: [amount] > 100 and [country] in ('TR', 'DE')  ·  fields: [name]  ·  parameters: ?name"
        }
        val operators = JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(2), JBUI.scale(2))).apply {
            listOf("+", "-", "*", "/", "%", "(", ")", "=", "<>", "<", "<=", ">", ">=", "and", "or", "not").forEach { add(operator(it)) }
        }
        val columns = JPanel(GridLayout(1, 3, JBUI.scale(6), 0)).apply {
            add(JPanel(BorderLayout(0, JBUI.scale(4))).apply {
                add(search, BorderLayout.NORTH)
                add(JBScrollPane(categoryList), BorderLayout.CENTER)
            })
            add(JBScrollPane(itemList))
            add(JBScrollPane(description))
            preferredSize = Dimension(JBUI.scale(760), JBUI.scale(240))
        }
        return JPanel(BorderLayout(0, JBUI.scale(6))).apply {
            add(JPanel(BorderLayout(0, JBUI.scale(4))).apply {
                add(com.intellij.ui.components.JBLabel(hint).apply { foreground = com.intellij.util.ui.UIUtil.getContextHelpForeground() }, BorderLayout.NORTH)
                add(JBScrollPane(text), BorderLayout.CENTER)
                add(JPanel(BorderLayout()).apply {
                    add(operators, BorderLayout.CENTER)
                    add(status, BorderLayout.EAST)
                }, BorderLayout.SOUTH)
            }, BorderLayout.NORTH)
            add(columns, BorderLayout.CENTER)
        }
    }

    override fun getPreferredFocusedComponent(): JComponent = text
}
