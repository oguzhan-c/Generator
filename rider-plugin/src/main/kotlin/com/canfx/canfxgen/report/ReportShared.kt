// ReportShared.kt: rapor sihirbazı ve web tasarımcının ortak tipleri: kaynak bilgisi ve önizleme penceresi.
package com.canfx.canfxgen.report

import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.util.Disposer
import com.intellij.ui.jcef.JBCefBrowser
import com.intellij.util.ui.JBUI
import java.awt.Dimension
import java.io.File
import javax.swing.JComponent

/** Veri kaynağı ve alanları (canfxgen report schema). */
internal data class SourceInfo(val name: String, val caption: String?, val fields: List<FieldInfo>)

internal data class FieldInfo(val name: String, val type: String, val caption: String?, val format: String? = null)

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
