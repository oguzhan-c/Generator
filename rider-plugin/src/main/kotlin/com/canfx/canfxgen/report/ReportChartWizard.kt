// ReportChartWizard.kt: grafik sihirbazı (DevExpress'teki Chart Wizard): tür, kategori, değer ve seri tek sayfada.
package com.canfx.canfxgen.report

import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.FormBuilder
import javax.swing.JComponent

/**
 * Grafik sihirbazı: türü, kategori alanını (tarihse toplama birimini), değeri (alan + özet) ve isteğe bağlı seri alanını
 * seçtirir; [apply] grafik öğesine yazar (diğer ayarlar korunur).
 */
internal class ReportChartWizard(project: Project, private val chart: MutableMap<String, Any?>, fields: List<FieldInfo>) : DialogWrapper(project) {
    private val kinds = arrayOf("Column", "Bar", "Line", "Area", "Pie", "Doughnut", "StackedColumn", "FullStackedColumn", "StackedBar", "StackedArea", "Spline", "StepLine", "Point", "Scatter", "Bubble")
    private val kind = ComboBox(kinds).apply { selectedItem = chart.text("kind") ?: "Column" }
    private val names = fields.map { it.name }.toTypedArray()
    private val category = ComboBox(names).apply {
        isEditable = true
        selectedItem = chart.text("category")?.removePrefix("[")?.removeSuffix("]") ?: names.firstOrNull()
    }
    private val dateGroup = ComboBox(arrayOf("None", "Day", "Week", "Month", "Quarter", "Year")).apply { selectedItem = chart.text("categoryDateGroup") ?: "None" }
    private val aggregate = ComboBox(arrayOf("Sum", "Count", "Avg", "Min", "Max", "CountDistinct"))
    private val value = ComboBox(arrayOf("") + fields.filter { it.type.contains("Number", ignoreCase = true) || it.type.contains("decimal", ignoreCase = true) || it.type.contains("int", ignoreCase = true) || it.type.contains("double", ignoreCase = true) }.map { it.name }.toTypedArray()).apply { isEditable = true }
    private val seriesField = ComboBox(arrayOf("") + names).apply { isEditable = true; selectedItem = chart.text("seriesField")?.removePrefix("[")?.removeSuffix("]") ?: "" }
    private val titleField = JBTextField(chart.text("title") ?: "")
    private val showValues = JBCheckBox("Show values", chart.flag("showValues"))
    private val showLegend = JBCheckBox("Show legend", chart.flag("showLegend", true))

    init {
        this.title = "Chart Wizard"
        init()
    }

    override fun createCenterPanel(): JComponent = FormBuilder.createFormBuilder()
        .addLabeledComponent("Chart type:", kind)
        .addLabeledComponent("Category (argument) field:", category)
        .addLabeledComponent("Date grouping:", dateGroup)
        .addLabeledComponent("Value:", javax.swing.JPanel(java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 0, 0)).apply { add(aggregate); add(value) })
        .addLabeledComponent("Series field (one series per value):", seriesField)
        .addLabeledComponent("Title:", titleField)
        .addComponent(showValues)
        .addComponent(showLegend)
        .panel

    /** Seçimleri öğeye yazar. */
    fun apply() {
        chart["kind"] = kind.selectedItem?.toString() ?: "Column"
        category.selectedItem?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { chart["category"] = if (it.startsWith("[") || '(' in it) it else "[$it]" }
        dateGroup.selectedItem?.toString().let { if (it == null || it == "None") chart.remove("categoryDateGroup") else chart["categoryDateGroup"] = it }
        val field = value.selectedItem?.toString()?.trim().orEmpty()
        val fn = aggregate.selectedItem?.toString() ?: "Sum"
        val expression = if (field.isEmpty()) "Count()" else "$fn([$field])"
        chart["series"] = arrayListOf<Any?>(linkedMapOf<String, Any?>("value" to expression))
        seriesField.selectedItem?.toString()?.trim().let { if (it.isNullOrEmpty()) chart.remove("seriesField") else chart["seriesField"] = if (it.startsWith("[")) it else "[$it]" }
        titleField.text.trim().let { if (it.isEmpty()) chart.remove("title") else chart["title"] = it }
        if (showValues.isSelected) chart["showValues"] = true else chart.remove("showValues")
        if (showLegend.isSelected) chart.remove("showLegend") else chart["showLegend"] = false
    }
}
