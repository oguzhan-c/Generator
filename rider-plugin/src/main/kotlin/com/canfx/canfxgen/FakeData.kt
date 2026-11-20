package com.canfx.canfxgen

import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.DialogPanel
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.bindIntText
import com.intellij.ui.dsl.builder.bindSelected
import com.intellij.ui.dsl.builder.bindText
import com.intellij.ui.dsl.builder.panel
import com.intellij.ui.table.JBTable
import java.awt.Dimension
import javax.swing.JComponent
import javax.swing.table.DefaultTableModel

// ====================================================================== Fake Data

/** Sahte veri diyaloğunun durumu (canfxgen generate fake-data --describe). */
class FakeDataState(json: Map<String, Any?>) {
    class Field(val name: String, val type: String, val nullable: Boolean, val kind: String, val enumValues: List<String>,
        val related: String?, val relatedReady: Boolean, val unique: Boolean, val maxLength: Int?)

    class Kind(val name: String, val usage: String, val description: String, val example: String)

    val entity: String = json.str("entity") ?: ""
    val file: String = json.str("file") ?: ""
    val exists: Boolean = json.bool("exists")
    val count: Int = (json["count"] as? Double)?.toInt() ?: 20
    val seed: String = (json["seed"] as? Double)?.toLong()?.toString() ?: "20260101"
    val fields: List<Field> = json["fields"].arr().map { it.obj() }.map {
        Field(it.str("name") ?: "", it.str("type") ?: "", it.bool("nullable"), it.str("kind") ?: "Null",
            it["enumValues"].arr().mapNotNull { v -> v as? String }, it.str("related"), it.bool("relatedReady"), it.bool("unique"),
            (it["maxLength"] as? Double)?.toInt())
    }
    val kinds: List<Kind> = json["kinds"].arr().map { it.obj() }.map {
        Kind(it.str("name") ?: "", it.str("usage") ?: "", it.str("description") ?: "", it.str("example") ?: "")
    }
    val skipped: List<String> = json["skipped"].arr().mapNotNull { it as? String }
    val preview: List<Map<String, String?>> = json["preview"].arr().map { r -> r.obj().mapValues { (_, v) -> v as? String } }
    val warnings: List<String> = json["warnings"].arr().mapNotNull { it as? String }
}

/**
 * Sahte veri: kayıt sayısı, tohum ve alan başına veri türü seçilir; "Refresh preview" seçilen ayarlarla örnek kayıtları
 * gösterir. Değerler canfxgen tarafından CanFx.FakeData ile üretilir ve HasData ile migration'a yazılır.
 */
class FakeDataDialog(private val project: Project, private val directory: String, private val entityPath: String, initial: FakeDataState) :
    DialogWrapper(project) {
    private var state = initial
    var count = initial.count
    var seed = initial.seed
    var remove = false
    val kinds = linkedMapOf<String, String>().apply { initial.fields.forEach { put(it.name, it.kind) } }

    private val previewModel = DefaultTableModel()
    private val warnings = JBLabel()
    private lateinit var form: DialogPanel

    init {
        title = "Fake Data: ${initial.entity}"
        setOKButtonText("Preview Changes")
        showPreview(initial)
        init()
    }

    private fun showPreview(described: FakeDataState) {
        state = described
        val columns = listOf("Id") + described.fields.map { it.name } + (described.preview.firstOrNull()?.keys?.filter { it == "CreatedAt" } ?: emptyList())
        previewModel.setDataVector(described.preview.map { row -> columns.map { row[it] ?: "null" }.toTypedArray() }.toTypedArray(), columns.toTypedArray())
        warnings.text = if (described.warnings.isEmpty()) "" else described.warnings.joinToString("<br/>", "<html>", "</html>") { "⚠ $it" }
    }

    /** Seçili ayarlarla canfxgen --describe çalıştırır ve önizlemeyi yeniler. */
    private fun refresh() {
        form.apply()   // sayı ve tohum alanlarındaki son değerler
        val result = ProgressManager.getInstance().runProcessWithProgressSynchronously<CanGenResult, RuntimeException>(
            { CanGenRunner.run(directory, *arguments(describe = true).toTypedArray()) }, "Generating preview", true, project
        )
        if (!result.ok) {
            Messages.showErrorDialog(project, result.error ?: "canfxgen failed.", title)
            return
        }
        showPreview(FakeDataState(result.json["fakeData"].obj()))
    }

    fun arguments(describe: Boolean = false): List<String> = buildList {
        addAll(listOf("generate", "fake-data", entityPath))
        if (remove && !describe) {
            add("--remove")
            return@buildList
        }
        addAll(listOf("--count", count.toString(), "--seed", seed.trim()))
        addAll(listOf("--kinds", kinds.entries.joinToString("; ") { "${it.key}=${it.value}" }))
        if (describe) add("--describe")
    }

    override fun createCenterPanel(): JComponent = createForm().also { form = it }

    private fun createForm(): DialogPanel = panel {
        row {
            label("<html>Values are generated with <b>CanFx.FakeData</b> and written to <code>${state.file}</code>; " +
                "<code>${state.entity}Configuration</code> gets <code>builder.HasData(...)</code>.<br/>" +
                "The same settings always give the same data. <b>HasData goes to every environment with the migration:</b> remove it before release.</html>")
        }
        row("Count:") { intTextField(1..10_000).bindIntText(::count) }
        row("Seed:") { textField().bindText(::seed).comment("Change it to get a different but still reproducible data set.") }

        group("Kind per field") {
            val usages = state.kinds.map { it.usage }
            for (field in state.fields) {
                val info = buildList {
                    add(field.type)
                    if (field.unique) add("unique")
                    field.maxLength?.let { add("max $it") }
                }.joinToString(", ")
                row("${field.name} ($info):") {
                    val options = buildList {
                        if (field.related != null) add("Related")
                        if (field.enumValues.isNotEmpty()) add("Pick(${field.enumValues.joinToString(", ")})")
                        add(field.kind)
                        addAll(usages)
                    }.distinct()
                    val combo = ComboBox(options.toTypedArray()).apply {
                        isEditable = true   // parametreler yazılabilir: Price(50, 5000)
                        selectedItem = kinds[field.name]
                        addActionListener { (selectedItem as? String)?.let { kinds[field.name] = it.trim() } }
                    }
                    cell(combo).align(AlignX.FILL)
                    val hint = when {
                        field.related != null && !field.relatedReady -> "Generate fake data for ${field.related} first."
                        field.related != null -> "Picked from ${field.related} fake data."
                        else -> state.kinds.firstOrNull { k -> kinds[field.name]?.startsWith(k.name) == true }?.let { "${it.description} (e.g. ${it.example})" } ?: ""
                    }
                    comment(hint)
                }
            }
            if (state.skipped.isNotEmpty()) row { comment("Not written: ${state.skipped.joinToString(", ")} (value object, system field or no setter).") }
        }

        group("Preview") {
            row { button("Refresh preview") { refresh() } }
            row {
                val table = JBTable(previewModel).apply { preferredScrollableViewportSize = Dimension(640, 120) }
                cell(JBScrollPane(table)).align(AlignX.FILL)
            }
            row { cell(warnings) }
        }

        if (state.exists) {
            row {
                checkBox("Remove the fake data of ${state.entity} (file and HasData line)").bindSelected(::remove)
                    .comment("Add a migration afterwards.")
            }
        }
    }

    override fun doValidate(): ValidationInfo? = when {
        seed.trim().toULongOrNull() == null -> ValidationInfo("Seed must be a positive whole number.")
        kinds.values.any { it.isBlank() } -> ValidationInfo("Every field needs a kind (Null for empty).")
        else -> null
    }
}

class FakeDataAction : CanFxAction() {
    override fun update(e: AnActionEvent) {
        val entity = e.getData(CommonDataKeys.VIRTUAL_FILE)?.let(EntityDetector::entityName)
        e.presentation.isEnabledAndVisible = e.project != null && entity != null
        if (entity != null) e.presentation.text = "Fake Data for $entity..."
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val file = e.getData(CommonDataKeys.VIRTUAL_FILE) ?: return
        val entity = EntityDetector.entityName(file) ?: return
        val directory = CanFxTargets.directoryOf(file)

        val result = ProgressManager.getInstance().runProcessWithProgressSynchronously<CanGenResult, RuntimeException>(
            { CanGenRunner.run(directory, "generate", "fake-data", file.path, "--describe") }, "Reading fake data of $entity", true, project
        )
        if (!result.ok) {
            Messages.showErrorDialog(project, result.error ?: "canfxgen failed.", "Fake Data: $entity")
            return
        }
        val dialog = FakeDataDialog(project, directory, file.path, FakeDataState(result.json["fakeData"].obj()))
        if (!dialog.showAndGet()) return

        CanFxFlow.run(project, "Fake data for $entity", directory, dialog.arguments(), preview = true,
            open = { changes -> changes.firstOrNull { it.path.endsWith("FakeData.cs") }?.path })
    }
}
