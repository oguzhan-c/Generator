package com.canfx.canfxgen

import com.intellij.icons.AllIcons
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.Messages
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.FormBuilder
import com.canfx.canfxgen.report.FieldInfo
import com.canfx.canfxgen.report.ReportJson
import com.canfx.canfxgen.report.ReportWizardBuilder
import com.canfx.canfxgen.report.ReportWizardDialog
import com.canfx.canfxgen.report.SourceInfo
import com.canfx.canfxgen.report.WizardChoices
import java.io.File
import javax.swing.JComponent

// ====================================================================== Report (entity → rapor kaynağı)

/** Rapor kaynağı diyaloğunun durumu (canfxgen generate report-source --describe). */
class ReportSourceState(json: Map<String, Any?>) {
    class Field(val property: String, val type: String, val field: String, val included: Boolean, val caption: String?, val format: String?)

    /** Entity'nin bir ilişkisi (yabancı anahtardan): hedef entity, görünen alanı ve rapora alınabilen alanları. */
    class Relation(val navigation: String, val entity: String, val displayField: String?, val fields: List<String>, val available: Boolean)

    val entity: String = json.str("entity") ?: ""
    val name: String = json.str("name") ?: ""
    val caption: String = json.str("caption") ?: ""
    val rowType: String = json.str("rowType") ?: ""
    val rowFile: String = json.str("rowFile") ?: ""
    val dbSet: String? = json.str("dbSet")
    val exists: Boolean = json.bool("exists")
    val defaultReport: String = json.str("defaultReport") ?: entity
    val fields: List<Field> = json["fields"].arr().map { it.obj() }.map {
        Field(it.str("property") ?: "", it.str("type") ?: "", it.str("field") ?: "", it.bool("included"), it.str("caption"), it.str("format"))
    }
    val warnings: List<String> = json["warnings"].arr().mapNotNull { it as? String }

    // Eski canfxgen bu alanları vermez: listeler boş kalır, ilişki penceresi açılmaz.
    val relations: List<Relation> = json["relations"].arr().map { it.obj() }.map { relation ->
        Relation(
            relation.str("navigation") ?: "",
            relation.str("entity") ?: "",
            relation.str("displayField"),
            relation["fields"].arr().mapNotNull { it as? String },
            relation.bool("available"),
        )
    }
    val details: List<String> = json["details"].arr().mapNotNull { it as? String }
}

/**
 * İlişkili entity'lerden rapora alınacak alanlar (canfxgen --relations): her ilişki için bir onay kutusu ve alan listesi.
 * Seçilen alanlar kaynağın satırına eklenir (CategoryId → CategoryName) ve sihirbazda sütun ya da grup olarak seçilebilir.
 */
internal class ReportRelationsDialog(
    project: Project,
    private val entity: String,
    relations: List<ReportSourceState.Relation>,
    private val details: List<String>,
) : DialogWrapper(project) {
    private class Row(val relation: ReportSourceState.Relation, val check: JBCheckBox, val fields: JBTextField)

    private val rows: List<Row> = relations.map { relation ->
        Row(
            relation,
            JBCheckBox("${relation.navigation} (${relation.entity})", relation.displayField != null),
            JBTextField(relation.displayField ?: "", 28).apply { toolTipText = "Fields of ${relation.entity}: ${relation.fields.joinToString(", ")}" },
        )
    }

    /** canfxgen --relations girdileri: Category.Name, Order.OrderDate ... */
    val entries: List<String>
        get() = rows.filter { it.check.isSelected }.flatMap { row ->
            row.fields.text.split(',').map { it.trim() }.filter { it.isNotEmpty() }.map { "${row.relation.navigation}.$it" }
        }

    init {
        title = "Report for $entity: Related Data"
        setOKButtonText("Next")
        init()
    }

    override fun createCenterPanel(): JComponent {
        val form = FormBuilder.createFormBuilder()
            .addComponent(JBLabel("$entity is linked to other entities. Choose the fields to bring into the report (comma separated):"))
        rows.forEach { row -> form.addLabeledComponent(row.check, row.fields) }
        if (details.isNotEmpty()) {
            form.addComponent(JBLabel("<html>For a master-detail report, start from the detail entity (${details.joinToString(", ")}),<br>include $entity fields here, then group by them in the wizard.</html>"))
        }
        return form.panel
    }
}

/** C# tipinden rapor alanı türü (Number, Date, Boolean, String). */
internal fun reportFieldType(clrType: String): String = when (clrType.trim().removeSuffix("?").substringAfterLast('.')) {
    "byte", "sbyte", "short", "ushort", "int", "uint", "long", "ulong", "float", "double", "decimal" -> "Number"
    "DateTime", "DateOnly", "DateTimeOffset" -> "Date"
    "bool" -> "Boolean"
    else -> "String"
}

/**
 * Wizard sonrası canfxgen bağımsız değişkenleri: kaynak (satır tipi + AddSource) ve sihirbazın raporu. Rapor içeriği geçici
 * bir JSON dosyasına yazılır (`--report-file`); canfxgen onu doğrulayıp Reports/<ad>.cfxreport olarak yazar.
 */
internal fun reportSourceArguments(entityPath: String, dialog: ReportWizardDialog, choices: WizardChoices, relations: List<String> = emptyList()): List<String> {
    val reportFile = File.createTempFile("canfx-report-", ".json").apply {
        deleteOnExit()
        writeText(ReportJson.write(ReportWizardBuilder.build(choices, dialog.reportName)))
    }
    return buildList {
        addAll(listOf("generate", "report-source", entityPath, "--name", dialog.sourceName))
        if (dialog.sourceCaption.isNotBlank()) addAll(listOf("--caption", dialog.sourceCaption))
        // Id her zaman (gizli) girer; listede olmadığı için ayrıca eklenir.
        addAll(listOf("--fields", (listOf("Id") + choices.included.map { dialog.propertyOf(it.name) }).joinToString(",")))
        val captions = choices.included.filter { !it.caption.isNullOrBlank() }
        if (captions.isNotEmpty()) addAll(listOf("--captions", captions.joinToString("; ") { "${dialog.propertyOf(it.name)}=${it.caption}" }))
        if (relations.isNotEmpty()) addAll(listOf("--relations", relations.joinToString(",")))
        addAll(listOf("--report", dialog.reportName, "--report-file", reportFile.absolutePath))
    }
}

/** Entity'ye sağ tık → CanFx → Report for {Entity}...: yalnızca projede raporlama açıksa görünür. */
class ReportSourceAction : CanFxAction() {
    init {
        templatePresentation.icon = AllIcons.Nodes.DataTables
    }

    override fun update(e: AnActionEvent) {
        val file = e.getData(CommonDataKeys.VIRTUAL_FILE)
        val entity = file?.let(EntityDetector::entityName)
        val root = CanFxTargets.solutionRoot(file)
        e.presentation.isEnabledAndVisible = e.project != null && entity != null && isReportingEnabled(root)
        if (entity != null) e.presentation.text = "Report for $entity..."
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val file = e.getData(CommonDataKeys.VIRTUAL_FILE) ?: return
        val entity = EntityDetector.entityName(file) ?: return
        val directory = CanFxTargets.directoryOf(file)

        val result = ProgressManager.getInstance().runProcessWithProgressSynchronously<CanGenResult, RuntimeException>(
            { CanGenRunner.run(directory, "generate", "report-source", file.path, "--describe") }, "Reading $entity", true, project
        )
        if (!result.ok) {
            Messages.showErrorDialog(project, result.error ?: "canfxgen failed.", "Report: $entity")
            return
        }
        val described = ReportSourceState(result.json["reportSource"].obj())
        if (described.dbSet == null) {
            Messages.showInfoMessage(project, "$entity has no DbSet yet. Generate its CRUD first (CanFx → Generate CRUD for $entity...).", "Report: $entity")
            return
        }

        // İlişkiler (EF Core modelinden): seçilen alanlar kaynağa eklenir, sonra sihirbaz onlarla birlikte açılır.
        var relations = emptyList<String>()
        val available = described.relations.filter { it.available }
        if (available.isNotEmpty()) {
            val picker = ReportRelationsDialog(project, entity, available, described.details)
            if (!picker.showAndGet()) return
            relations = picker.entries
        }
        val chosenRelations = relations
        val state = if (chosenRelations.isEmpty()) described else {
            val again = ProgressManager.getInstance().runProcessWithProgressSynchronously<CanGenResult, RuntimeException>(
                { CanGenRunner.run(directory, "generate", "report-source", file.path, "--describe", "--relations", chosenRelations.joinToString(",")) },
                "Reading $entity", true, project
            )
            if (!again.ok) {
                Messages.showErrorDialog(project, again.error ?: "canfxgen failed.", "Report: $entity")
                return
            }
            ReportSourceState(again.json["reportSource"].obj())
        }
        // DevExpress'teki gibi adım adım sihirbaz: tür, veri ve sütunlar, gruplama, özetler, düzen, başlık.
        val source = SourceInfo(
            state.name,
            state.caption,
            state.fields.filter { it.property != "Id" }.map { FieldInfo(it.field, reportFieldType(it.type), it.caption, it.format) },
        )
        val dialog = ReportWizardDialog(project, listOf(source), state.name, state)
        if (!dialog.showAndGet()) return
        val choices = dialog.choices ?: return
        val arguments = reportSourceArguments(file.path, dialog, choices, chosenRelations)

        // Uygulandıktan sonra rapor dosyası (varsa) tasarımcıda, yoksa satır tipi açılır.
        CanFxFlow.run(project, "Report for $entity", directory, arguments, preview = true,
            open = { changes ->
                changes.firstOrNull { it.kind == "created" && it.path.endsWith(".cfxreport") }?.path
                    ?: changes.firstOrNull { it.path.endsWith("${state.rowType}.cs") }?.path
            })
    }

    companion object {
        /** Projede raporlama açık mı: canfx.json → Reporting; canfx.json yoksa (eski projeler) kurulum kodundan. */
        fun isReportingEnabled(root: File?): Boolean {
            if (root == null) return false
            val options = CanFxTargets.templateOptions(root)
            if (options.containsKey("Reporting")) return options["Reporting"] == true
            return File(root, "src").listFiles()?.filter { it.isDirectory && it.name.endsWith(".Persistence") }
                ?.any { File(it, "PersistenceServiceRegistration.cs").takeIf(File::exists)?.readText()?.contains("AddCanReporting(") == true } == true
        }
    }
}
