// ReportCanvas.kt: Tasarım yüzeyi: cetveller, bant şeritleri, öğeler; seçme (çoklu), taşıma, boyutlandırma, hizalama, sürükle-bırak.
package com.canfx.canfxgen.report

import com.canfx.canfxgen.Json
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.ui.JBColor
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Cursor
import java.awt.Dimension
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.Point
import java.awt.Rectangle
import java.awt.RenderingHints
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.event.ActionEvent
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.geom.AffineTransform
import java.awt.geom.Line2D
import java.awt.geom.Path2D
import javax.swing.AbstractAction
import javax.swing.JComponent
import javax.swing.JMenu
import javax.swing.JMenuItem
import javax.swing.JPanel
import javax.swing.JPopupMenu
import javax.swing.KeyStroke
import javax.swing.TransferHandler

/** Yüzeyin dış dünyayla bağı (düzenleyici paneli). */
internal interface ReportCanvasHost {
    val model: ReportModel?

    /** Ağaç değişti: dosyaya yazılır (geri alınabilir tek adım). */
    fun changed(name: String)

    /** Seçim değişti: özellik paneli, gezgin ve durum çubuğu yenilenir. */
    fun selectionChanged()

    /** Metin öğesinin metnini düzenle (çift tık). */
    fun editText(item: MutableMap<String, Any?>)

    /** Durum çubuğu metni (seçili öğe, konum ve ölçü). */
    fun status(text: String)

    /** Öğenin smart tag menüsü (DevExpress'teki köşe oku: sık kullanılan ayarlar). */
    fun smartTag(item: MutableMap<String, Any?>, x: Int, y: Int)
}

/** Hizalama işlemleri (çoklu seçim; ilk seçilen öğe ölçüt). */
internal enum class AlignKind {
    Lefts, Centers, Rights, Tops, Middles, Bottoms, SameWidth, SameHeight, SameSize, CenterInBand, CenterVerticallyInBand,
    SpaceAcross, SpaceDown, RemoveHorizontalSpace, RemoveVerticalSpace, AlignToGrid,
}

/**
 * Raporun bantları ve öğeleri (DevExpress tasarımcısındaki yüzey gibi): üstte ve solda mm cetveli, her bandın üstünde
 * daraltılabilir başlık şeridi (ad + ne zaman basıldığı), noktalı ızgara. Ölçüler modelde mm; ekranda [zoom] ile piksel.
 * Taşıma ve boyutlandırma 1 mm ızgaraya oturur (Alt: 0,1 mm). Shift/Cmd ile çoklu seçim, boş alanda sürükleyerek
 * çerçeveyle seçim. Değişiklik fare bırakılınca tek adım olarak kaydedilir.
 */
internal class ReportCanvas(private val host: ReportCanvasHost) : JPanel() {
    var zoom = 1.25
        set(value) {
            field = value.coerceIn(0.5, 3.0)
            revalidate()
            repaint()
        }

    /** Seçili bant ([BandRef.slot]); öğe seçimi bu bandın içinde. */
    var selectedSlot: String? = null
        private set

    /** Seçili öğeler (son seçilen birincil: boyutlandırma ve özellikler onun). */
    val selection: MutableList<MutableMap<String, Any?>> = ArrayList()

    val selectedItem: MutableMap<String, Any?>? get() = selection.lastOrNull()

    /**
     * Seçili panelin içinden seçilen öğe (panelde çift tık ya da Report Explorer): özellikler onun, yüzeyde kesik çerçeve.
     * Taşıma ve boyutlandırma panelin kendisine uygulanır; iç öğenin yeri özelliklerden (panele göre mm) değişir.
     */
    var panelChild: MutableMap<String, Any?>? = null
        private set

    /** Özellik paneli ve gezginin hedefi: panelin iç öğesi ya da seçili öğe. */
    val editTarget: MutableMap<String, Any?>? get() = panelChild ?: selectedItem

    /** Dosya okunamıyorsa yüzeyde gösterilen hata. */
    var error: String? = null
        set(value) {
            field = value
            repaint()
        }

    /** Izgara ve yapışma (Designer Options; IDE genelinde saklanır). */
    var options: DesignerOptions = DesignerOptions.load()
        set(value) {
            field = value
            repaint()
        }

    /** Daraltılmış bantlar (yalnızca görünüm; dosyaya yazılmaz). */
    private val collapsed = HashSet<String>()

    private enum class Mode { None, Move, Resize, BandHeight, Marquee }

    private data class BandLayout(val ref: BandRef, val headerTop: Int, val top: Int, val height: Int)

    private var mode = Mode.None
    private var copiedFrom: String? = null
    private var dragStart = Point()
    private var dragNow = Point()
    private var originals: Map<MutableMap<String, Any?>, DoubleArray> = emptyMap()
    private var bandOriginal = 0.0
    private var dragged = false

    /** Taşırken akıllı hizalama çizgileri (mm; DevExpress'teki Snap Lines): dikey x'ler ve yatay y'ler. */
    private var guidesX: List<Double> = emptyList()
    private var guidesY: List<Double> = emptyList()

    init {
        background = JBColor(Color(0xE4E6EB), Color(0x2B2D30))
        isFocusable = true
        val mouse = object : MouseAdapter() {
            override fun mousePressed(e: MouseEvent) = press(e)
            override fun mouseDragged(e: MouseEvent) = drag(e)
            override fun mouseReleased(e: MouseEvent) = release(e)
            override fun mouseMoved(e: MouseEvent) = hover(e)
            override fun mouseExited(e: MouseEvent) {
                pointer = null
                publishStatus()
            }
            override fun mouseClicked(e: MouseEvent) {
                if (e.clickCount != 2 || e.button != MouseEvent.BUTTON1) return
                val panel = selectedItem?.takeIf { it.text("type") == "panel" }
                val layout = layoutAt(e.point)
                if (panel != null && layout != null && layout.ref.slot == selectedSlot) {
                    val child = childAt(panel, layout, e.point)
                    if (child != null && child === panelChild) {
                        if (child.text("type") == "text") host.editText(child)
                    } else {
                        panelChild = child
                        afterSelection()
                    }
                    return
                }
                // Yerinde düzenleme (DevExpress'teki gibi): metin kutusunda yazılır; Ctrl+E ifade düzenleyicisini açar.
                selectedItem?.takeIf { it.text("type") == "text" || it.text("type") == "richtext" }?.let { editInPlace(it) }
            }
        }
        addMouseListener(mouse)
        addMouseMotionListener(mouse)
        transferHandler = DropHandler()
        keys()
    }

    private val ruler = JBUI.scale(20)
    private val left get() = ruler + JBUI.scale(12)
    private val headerHeight = JBUI.scale(20)
    private val gap = JBUI.scale(2)

    private val pxPerMm: Double get() = zoom * 96.0 / 25.4

    private fun px(mm: Double): Int = Math.round(mm * pxPerMm).toInt()

    private fun toMm(px: Int): Double = px / pxPerMm

    private fun layouts(): List<BandLayout> {
        val model = host.model ?: return emptyList()
        var y = ruler + JBUI.scale(8)
        return model.bands().map { ref ->
            val height = if (ref.slot in collapsed) 0 else maxOf(px(ref.band.num("height", 10.0)), JBUI.scale(3))
            val layout = BandLayout(ref, y, y + headerHeight, height)
            y += headerHeight + height + gap
            layout
        }
    }

    override fun getPreferredSize(): Dimension {
        val model = host.model ?: return Dimension(600, 400)
        val last = layouts().lastOrNull()
        return Dimension(left + px(model.contentWidth) + JBUI.scale(40), (last?.let { it.top + it.height } ?: 0) + JBUI.scale(40))
    }

    fun select(slot: String?, item: MutableMap<String, Any?>?) {
        selectedSlot = slot
        selection.clear()
        panelChild = null
        if (item != null) {
            // Panelin iç öğesi (Report Explorer): panel seçilir, öğe iç seçim olur.
            val items = slot?.let { host.model?.band(it) }?.band?.let { ReportModel.items(it) }.orEmpty()
            val owner = if (items.any { it === item }) null else items.mapNotNull { it.mutableObj() }.firstOrNull { panelOf(it, item) }
            if (owner != null) {
                selection.add(owner)
                panelChild = item
            } else {
                selection.add(item)
            }
        }
        afterSelection()
    }

    /** [item] bu panelin (ya da içindeki panellerin) öğesi mi. */
    private fun panelOf(panel: Map<String, Any?>, item: Any?): Boolean =
        panel.text("type") == "panel" && panel["items"].mutableArr().orEmpty().any { it === item || (it.mutableObj()?.let { p -> panelOf(p, item) } == true) }

    /** Açık yerinde düzenleyici (varsa). */
    private var inPlace: javax.swing.JTextField? = null

    /**
     * Metni öğenin üstünde açılan kutuda düzenler: Enter kaydeder, Esc vazgeçer, odak çıkınca kaydeder, Ctrl+E Expression
     * Editor'u açar. Çok satırlı metin (satır sonu içeren) ifade düzenleyicisinde düzenlenir.
     */
    fun editInPlace(item: MutableMap<String, Any?>) {
        val current = item.text("text") ?: ""
        val layout = layouts().firstOrNull { it.ref.slot == selectedSlot } ?: return
        if ('\n' in current) {
            host.editText(item)
            return
        }
        finishInPlace(commit = false)
        val r = bounds(item, layout)
        val field = javax.swing.JTextField(current)
        fun commit(save: Boolean) {
            if (inPlace !== field) return
            inPlace = null
            remove(field)
            repaint()
            if (save && field.text != current) {
                item["text"] = field.text
                host.changed("Edit text")
            }
            requestFocusInWindow()
        }
        field.setBounds(r.x, r.y, maxOf(r.width, JBUI.scale(60)), maxOf(r.height, field.preferredSize.height))
        field.addActionListener { commit(true) }
        field.addFocusListener(object : java.awt.event.FocusAdapter() {
            override fun focusLost(e: java.awt.event.FocusEvent) = commit(true)
        })
        field.inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "cancel")
        field.actionMap.put("cancel", object : AbstractAction() {
            override fun actionPerformed(e: ActionEvent) = commit(false)
        })
        field.inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_E, java.awt.Toolkit.getDefaultToolkit().menuShortcutKeyMaskEx), "expression")
        field.actionMap.put("expression", object : AbstractAction() {
            override fun actionPerformed(e: ActionEvent) {
                commit(true)
                host.editText(item)
            }
        })
        setLayout(null)
        add(field)
        inPlace = field
        field.requestFocusInWindow()
        field.selectAll()
    }

    private fun finishInPlace(commit: Boolean) {
        val field = inPlace ?: return
        if (!commit) {
            inPlace = null
            remove(field)
        } else {
            field.postActionEvent()
        }
    }

    /** Panelin içinde noktadaki öğe (üstteki); konumlar panele göre. */
    private fun childAt(panel: Map<String, Any?>, layout: BandLayout, p: Point): MutableMap<String, Any?>? =
        panel["items"].mutableArr().orEmpty().mapNotNull { it.mutableObj() }.lastOrNull { child ->
            val placed = LinkedHashMap(child).apply { put("x", panel.num("x") + child.num("x")); put("y", panel.num("y") + child.num("y")) }
            bounds(placed, layout).also { it.grow(JBUI.scale(2), JBUI.scale(2)) }.contains(p)
        }

    private fun afterSelection() {
        host.selectionChanged()
        updateStatus()
        repaint()
    }

    /** Dosya yeniden okununca: seçim bant + sıra numaralarıyla geri getirilir. */
    fun reselect(slot: String?, indexes: List<Int>) {
        val band = slot?.let { host.model?.band(it) }
        selectedSlot = band?.slot
        selection.clear()
        panelChild = null
        if (band != null) indexes.mapNotNull { ReportModel.items(band.band).getOrNull(it).mutableObj() }.forEach(selection::add)
        afterSelection()
    }

    val selectedIndexes: List<Int>
        get() {
            val band = selectedSlot?.let { host.model?.band(it) } ?: return emptyList()
            val items = ReportModel.items(band.band)
            return selection.map { s -> items.indexOfFirst { it === s } }.filter { it >= 0 }
        }

    /** Collapse Other Bands: yalnızca bu bant açık kalır (yalnızca görünüm). */
    fun collapseOthers(slot: String) {
        collapsed.clear()
        host.model?.bands()?.map { it.slot }?.filter { it != slot }?.forEach { collapsed.add(it) }
        revalidate()
        repaint()
    }

    fun expandAll() {
        collapsed.clear()
        revalidate()
        repaint()
    }

    fun toggleCollapsed(slot: String) {
        if (!collapsed.add(slot)) collapsed.remove(slot)
        revalidate()
        repaint()
    }

    // ============================================================ çizim

    override fun paintComponent(g: Graphics) {
        super.paintComponent(g)
        val g2 = g as Graphics2D
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)

        error?.let {
            g2.color = JBColor.RED
            g2.font = UIUtil.getLabelFont()
            g2.drawString("The file cannot be shown: $it", left, JBUI.scale(40))
            g2.drawString("Fix it in the Text tab.", left, JBUI.scale(60))
            return
        }

        val model = host.model ?: return
        val width = px(model.contentWidth)
        val layouts = layouts()
        for (layout in layouts) {
            paintBandHeader(g2, layout, width)
            if (layout.height == 0) continue

            // Kağıt, ızgara, kenar çizgileri
            g2.color = Color.WHITE
            g2.fillRect(left, layout.top, width, layout.height)
            layout.ref.band.text("background")?.let(::color)?.let {
                g2.color = it
                g2.fillRect(left, layout.top, width, layout.height)
            }
            grid(g2, layout, width)
            g2.color = JBColor(Color(0xC4C8D0), Color(0xC4C8D0))
            g2.drawRect(left, layout.top, width, layout.height)
            paintVerticalLimit(g2, layout)

            val clip = g2.clip
            g2.clipRect(left, layout.top, width + 1, layout.height + 1)
            for (item in ReportModel.items(layout.ref.band).mapNotNull { it.mutableObj() })
                paintItem(g2, item, layout)
            g2.clip = clip

            if (layout.ref.slot == selectedSlot) {
                selection.forEach { paintSelection(g2, it, layout, primary = it === selectedItem) }
                val panel = selectedItem
                val child = panelChild
                if (panel != null && child != null) {
                    val placed = LinkedHashMap(child).apply { put("x", panel.num("x") + child.num("x")); put("y", panel.num("y") + child.num("y")) }
                    val r = bounds(placed, layout)
                    g2.color = JBColor(Color(0xF59E0B), Color(0xF59E0B))
                    g2.stroke = BasicStroke(1.5f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, floatArrayOf(4f, 3f), 0f)
                    g2.drawRect(r.x - 1, r.y - 1, r.width + 2, maxOf(r.height, 2) + 2)
                    g2.stroke = BasicStroke(1f)
                }
                if (mode == Mode.Move && dragged) paintGuides(g2, layout, width)
            }
        }

        paintCrossBands(g2, model, layouts)

        if (mode == Mode.Marquee && dragged) {
            val r = Rectangle(dragStart).apply { add(dragNow) }
            g2.color = JBColor(Color(0x2F7BEE, false), Color(0x4A8FF5, false))
            g2.stroke = BasicStroke(1f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, floatArrayOf(3f, 3f), 0f)
            g2.draw(r)
            g2.stroke = BasicStroke(1f)
        }

        paintRulers(g2, layouts, width)
    }

    /** Dikey bandın sütun genişliği: kesik dikey çizgi (öğeler bu genişlik içinde kalmalı), dışı hafif gölgeli. */
    private fun paintVerticalLimit(g2: Graphics2D, layout: BandLayout) {
        val key = layout.ref.slot.removePrefix("verticalBands.").takeIf { layout.ref.slot.startsWith("verticalBands.") } ?: return
        val limit = left + px(verticalWidth(key, if (key == "header") 40.0 else 30.0))
        val right = left + px(host.model?.contentWidth ?: 0.0)
        if (limit < right) {
            g2.color = JBColor(Color(0, 0, 0, 18), Color(255, 255, 255, 18))
            g2.fillRect(limit, layout.top, right - limit, layout.height)
        }
        g2.color = JBColor(Color(0x2F7BEE), Color(0x4A8FF5))
        g2.stroke = BasicStroke(1f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, floatArrayOf(4f, 3f), 0f)
        g2.drawLine(limit, layout.top, limit, layout.top + layout.height)
        g2.stroke = BasicStroke(1f)
    }

    /** DevExpress'teki bant şeridi: ▼/▶ daralt, renkli simge, ad ve ne zaman basıldığı. */
    private fun paintBandHeader(g2: Graphics2D, layout: BandLayout, width: Int) {
        val selectedBand = layout.ref.slot == selectedSlot && selection.isEmpty()
        g2.color = if (selectedBand) JBColor(Color(0xCFE0F8), Color(0x2F4A6B)) else JBColor(Color(0xF0F1F4), Color(0x3A3D41))
        g2.fillRect(left, layout.headerTop, width, headerHeight)
        g2.color = JBColor(Color(0xC4C8D0), Color(0x55585D))
        g2.drawRect(left, layout.headerTop, width, headerHeight)

        val mid = layout.headerTop + headerHeight / 2
        g2.color = JBColor(Color(0x6B7280), Color(0xA0A4AA))
        g2.font = UIUtil.getLabelFont().deriveFont(Font.PLAIN, JBUI.scale(10).toFloat())
        g2.drawString(if (layout.height == 0) "▶" else "▼", left + JBUI.scale(5), mid + JBUI.scale(4))
        g2.color = bandColor(layout.ref.slot)
        g2.fillRect(left + JBUI.scale(18), mid - JBUI.scale(5), JBUI.scale(10), JBUI.scale(10))

        g2.font = UIUtil.getLabelFont().deriveFont(Font.BOLD, JBUI.scale(11).toFloat())
        g2.color = JBColor(Color(0x30343B), Color(0xDDDDDD))
        val x = left + JBUI.scale(34)
        g2.drawString(layout.ref.label, x, mid + JBUI.scale(4))
        val labelWidth = g2.fontMetrics.stringWidth(layout.ref.label)
        g2.font = UIUtil.getLabelFont().deriveFont(Font.PLAIN, JBUI.scale(10).toFloat())
        g2.color = JBColor(Color(0x7A808A), Color(0x9A9EA5))
        g2.drawString(describe(layout.ref) + flags(layout.ref.band), x + labelWidth + JBUI.scale(8), mid + JBUI.scale(4))
    }

    private fun describe(ref: BandRef): String = when {
        ref.slot == "topMargin" -> "[inside the top margin of every page]"
        ref.slot == "bottomMargin" -> "[inside the bottom margin of every page]"
        ref.slot == "verticalBands.header" -> "[first column of every strip, ${ReportJson.number(verticalWidth("header", 40.0))} mm]"
        ref.slot == "verticalBands.detail" -> "[one column per row, ${ReportJson.number(verticalWidth("detail", 30.0))} mm]"
        ref.slot == "verticalBands.total" -> "[after the last row: totals, ${ReportJson.number(verticalWidth("total", 30.0))} mm]"
        ref.slot == "reportHeader" -> "[once, at the start]"
        ref.slot == "pageHeader" -> "[on every page]"
        ref.slot == "detail" -> "[once per row]"
        ref.slot == "reportFooter" -> "[once, at the end: totals]"
        ref.slot == "pageFooter" -> "[at the bottom of every page]"
        ref.slot == "noData" -> "[when there are no rows]"
        ref.slot.endsWith(".header") -> "[when the group value changes]"
        ref.slot.endsWith(".footer") -> "[after each group: group totals]"
        else -> ""
    }

    /** Dikey bandın sütun genişliği (mm). */
    private fun verticalWidth(key: String, default: Double): Double =
        host.model?.root?.get("verticalBands").mutableObj()?.num("${key}Width", default) ?: default

    private fun flags(band: Map<String, Any?>): String = buildList {
        if (!band.flag("keepTogether", true)) add("can break")
        if (band.flag("pageBreakBefore")) add("new page before")
        if (band.flag("pageBreakAfter")) add("new page after")
        band.text("visible")?.takeIf { it.isNotBlank() }?.let { add("visible if $it") }
    }.let { if (it.isEmpty()) "" else "  · " + it.joinToString(" · ") }

    private fun bandColor(slot: String): Color = when {
        slot == "detail" -> JBColor(Color(0x3B82F6), Color(0x3B82F6))
        slot.startsWith("groups") -> JBColor(Color(0xF59E0B), Color(0xF59E0B))
        slot.startsWith("page") -> JBColor(Color(0x8B5CF6), Color(0x8B5CF6))
        slot == "noData" -> JBColor(Color(0x9CA3AF), Color(0x9CA3AF))
        else -> JBColor(Color(0x10B981), Color(0x10B981))
    }

    private fun grid(g2: Graphics2D, layout: BandLayout, width: Int) {
        if (!options.showGrid) return
        // Uzaklaştırınca noktalar sıklaşmasın: en az 4 piksel aralık.
        var step = options.gridStep
        while (px(step) < JBUI.scale(4)) step *= 2
        g2.color = JBColor(Color(0xD5D9E0), Color(0xD5D9E0))
        var y = 0.0
        while (px(y) <= layout.height) {
            var x = 0.0
            while (px(x) <= width) {
                g2.fillRect(left + px(x), layout.top + px(y), 1, 1)
                x += step
            }
            y += step
        }
    }

    /** Üstte ve solda mm cetveli; seçili öğenin aralığı mavi. */
    private fun paintRulers(g2: Graphics2D, layouts: List<BandLayout>, width: Int) {
        val visible = visibleRect
        val rulerColor = JBColor(Color(0xF7F8FA), Color(0x313338))
        val tick = JBColor(Color(0x8A8F98), Color(0x8A8F98))
        g2.font = UIUtil.getLabelFont().deriveFont(Font.PLAIN, JBUI.scale(9).toFloat())

        // Üst cetvel (kaydırınca üstte kalır)
        val top = visible.y
        g2.color = rulerColor
        g2.fillRect(visible.x, top, visible.width, ruler)
        selectionRange()?.let { (from, to) ->
            g2.color = JBColor(Color(0xBFD6F8), Color(0x2F4A6B))
            g2.fillRect(left + px(from), top, maxOf(1, px(to - from)), ruler)
        }
        g2.color = tick
        val unit = host.model?.root?.text("unit") ?: "Millimeter"
        if (unit == "Inch" || unit == "HundredthsOfAnInch") {
            // İnç cetveli: 1/8 inç çentikler, her inçte sayı.
            var eighth = 0
            while (px(eighth * 25.4 / 8) <= width) {
                val x = left + px(eighth * 25.4 / 8)
                val length = when { eighth % 8 == 0 -> ruler / 2; eighth % 4 == 0 -> ruler / 3; else -> ruler / 6 }
                if (zoom >= 1.0 || eighth % 2 == 0) g2.drawLine(x, top + ruler - length, x, top + ruler)
                if (eighth % 8 == 0 && eighth > 0) g2.drawString("${eighth / 8}\"", x + JBUI.scale(2), top + JBUI.scale(10))
                eighth++
            }
        } else {
            // Metrik cetvel: mm çentikler, her cm'de sayı (Pixel biriminde 96 dpi px).
            var mm = 0
            while (px(mm.toDouble()) <= width) {
                val x = left + px(mm.toDouble())
                val length = when { mm % 10 == 0 -> ruler / 2; mm % 5 == 0 -> ruler / 3; else -> ruler / 6 }
                if (zoom >= 1.0 || mm % 5 == 0) g2.drawLine(x, top + ruler - length, x, top + ruler)
                if (mm % 10 == 0 && mm > 0) {
                    val label = if (unit == "Pixel") Math.round(mm * 96 / 25.4).toString() else (mm / 10).toString()
                    g2.drawString(label, x + JBUI.scale(2), top + JBUI.scale(10))
                }
                mm++
            }
        }
        g2.drawLine(visible.x, top + ruler, visible.x + visible.width, top + ruler)

        // Sol cetvel: her bandın kendi 0'ı
        val x0 = visible.x
        g2.color = rulerColor
        g2.fillRect(x0, top + ruler, ruler, visible.height)
        g2.color = tick
        for (layout in layouts) {
            if (layout.height == 0) continue
            var y = 0
            while (px(y.toDouble()) <= layout.height) {
                val py = layout.top + px(y.toDouble())
                if (py > top + ruler) {
                    val length = when { y % 10 == 0 -> ruler / 2; y % 5 == 0 -> ruler / 3; else -> ruler / 6 }
                    if (zoom >= 1.0 || y % 5 == 0) g2.drawLine(x0 + ruler - length, py, x0 + ruler, py)
                }
                y++
            }
        }
        g2.drawLine(x0 + ruler, top + ruler, x0 + ruler, top + visible.height)
        g2.color = rulerColor
        g2.fillRect(x0, top, ruler, ruler)
    }

    private fun selectionRange(): Pair<Double, Double>? {
        if (selection.isEmpty()) return null
        return selection.minOf { it.num("x") } to selection.maxOf { it.num("x") + it.num("width", 30.0) }
    }

    private fun bounds(item: Map<String, Any?>, layout: BandLayout): Rectangle =
        Rectangle(left + px(item.num("x")), layout.top + px(item.num("y")), maxOf(px(item.num("width", 30.0)), 1), px(item.num("height", 6.0)))

    private fun paintItem(g2: Graphics2D, item: Map<String, Any?>, layout: BandLayout) {
        val r = bounds(item, layout)
        when (item.text("type")) {
            "line" -> {
                g2.color = color(item.text("color")) ?: Color.BLACK
                g2.stroke = dashed(maxOf(1f, (item.num("thickness", 0.5) * zoom * 96 / 72).toFloat()), item.text("dash"))
                g2.draw(Line2D.Double(r.x.toDouble(), r.y.toDouble(), (r.x + r.width).toDouble(), (r.y + r.height).toDouble()))
                g2.stroke = BasicStroke(1f)
            }
            "rectangle" -> {
                color(item.text("fill"))?.let { g2.color = it; g2.fillRect(r.x, r.y, r.width, r.height) }
                g2.color = color(item.text("borderColor")) ?: Color.BLACK
                g2.stroke = dashed(1f, item.text("dash"))
                if (item.num("borderWidth", 0.5) > 0) g2.drawRect(r.x, r.y, r.width, r.height)
                g2.stroke = BasicStroke(1f)
            }
            "shape" -> paintShape(g2, item, r)
            "comb" -> paintComb(g2, item, r)
            "toc" -> paintContents(g2, item, r)
            // Zengin metin: işaretleme / RTF denetim sözcükleri atılıp düz metin gösterilir.
            "richtext" -> paintText(g2, LinkedHashMap(item).apply { put("text", plainRich(item.text("text") ?: "")) }, r)
            "table" -> paintTable(g2, item, r)
            "matrix" -> placeholder(g2, r, "Matrix", matrixSummary(item))
            "chart" -> paintChart(g2, item, r)
            "image" -> paintImage(g2, item, r)
            "pdf" -> placeholder(g2, r, "PDF Content", when {
                !item.text("source").isNullOrBlank() -> "source: " + item.text("source")
                !item.text("data").isNullOrBlank() -> "embedded PDF" + (item.text("pageRange")?.let { ", pages $it" } ?: "") + if (item.flag("generateOwnPages", true)) ", own pages" else ", first page"
                else -> "(load a PDF)"
            })
            "subreport" -> placeholder(g2, r, "Subreport", item.text("reportName")?.takeIf { it.isNotBlank() } ?: if (item["report"] != null) "(inline report)" else "(choose a report)")
            "checkbox" -> paintCheckBox(g2, item, r)
            "pageinfo" -> paintText(g2, LinkedHashMap(item).apply { put("text", pageInfoText(item)) }, r)
            "pagebreak" -> paintPageBreak(g2, r)
            "barcode" -> paintBarcode(g2, item, r)
            "panel" -> paintPanel(g2, item, r, layout)
            "sparkline" -> paintSparkline(g2, item, r)
            "gauge" -> paintGauge(g2, item, r)
            else -> paintText(g2, item, r)
        }
    }

    /** Onay kutusu: kutu (işaret ifadesi sabit true ise tik) ve yanında metin. */
    private fun paintCheckBox(g2: Graphics2D, item: Map<String, Any?>, r: Rectangle) {
        val box = minOf(px(item.num("glyphSize", 3.5)), r.height, r.width)
        val right = item.text("glyphAlign") == "Right"
        val bx = if (right) r.x + r.width - box else r.x
        val by = r.y + (r.height - box) / 2
        g2.color = Color.WHITE
        g2.fillRect(bx, by, box, box)
        g2.color = color(item.text("color")) ?: Color.BLACK
        g2.drawRect(bx, by, box, box)
        if (item.text("checked")?.trim().equals("true", ignoreCase = true)) {
            g2.stroke = BasicStroke(maxOf(1f, box / 8f))
            g2.drawLine(bx + box / 5, by + box / 2, bx + box * 2 / 5, by + box * 4 / 5)
            g2.drawLine(bx + box * 2 / 5, by + box * 4 / 5, bx + box * 4 / 5, by + box / 5)
            g2.stroke = BasicStroke(1f)
        }
        val gap = px(1.0)
        val textArea = if (right) Rectangle(r.x, r.y, r.width - box - gap, r.height) else Rectangle(r.x + box + gap, r.y, r.width - box - gap, r.height)
        item.text("text")?.takeIf { it.isNotEmpty() }?.let { drawText(g2, display(it), textArea, item.num("fontSize", 9.0), 0, "Left", color(item.text("color")) ?: Color.BLACK) }
    }

    /** Sayfa bilgisinin yüzeydeki görünümü (# sayfa numarası yerine). */
    private fun pageInfoText(item: Map<String, Any?>): String {
        item.text("format")?.takeIf { it.isNotBlank() }?.let { return it.replace("{0}", "#").replace("{1}", "#") }
        return when (item.text("kind") ?: "NumberOfTotal") {
            "PageNumber" -> "[Page #]"
            "TotalPages" -> "[Total Pages]"
            "DateTime" -> "[Date Time]"
            "RowNumber" -> "[Row #]"
            else -> "Page # of #"
        }
    }

    /** Sayfa sonu: bant genişliğinde kesikli kırmızı çizgi. */
    private fun paintPageBreak(g2: Graphics2D, r: Rectangle) {
        g2.color = JBColor(Color(0xD14343), Color(0xE06C6C))
        g2.stroke = BasicStroke(1.5f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, floatArrayOf(6f, 4f), 0f)
        val width = maxOf(r.width, px(40.0))
        g2.drawLine(r.x, r.y, r.x + width, r.y)
        g2.stroke = BasicStroke(1f)
        g2.font = Font(Font.SANS_SERIF, Font.ITALIC, JBUI.scale(9))
        g2.drawString("Page Break", r.x + JBUI.scale(4), r.y - JBUI.scale(2))
    }

    /** Barkod: metinden türetilen örnek çubuklar (QR'de kareler); gerçek kodlama çalışırken. */
    private fun paintBarcode(g2: Graphics2D, item: Map<String, Any?>, r: Rectangle) {
        g2.color = color(item.text("background")) ?: Color.WHITE
        g2.fillRect(r.x, r.y, r.width, r.height)
        val ink = color(item.text("color")) ?: Color.BLACK
        val text = item.text("text") ?: ""
        val showText = item.flag("showText", true) && item.text("symbology") != "QRCode"
        val textHeight = if (showText) px(3.0) else 0
        var seed = text.hashCode().toLong() xor 0x5DEECE66DL
        fun next(bound: Int): Int {
            seed = (seed * 0x5DEECE66DL + 0xBL) and ((1L shl 48) - 1)
            return ((seed ushr 17) % bound).toInt().let { if (it < 0) -it else it }
        }
        g2.color = ink
        if (item.text("symbology") == "QRCode") {
            val size = minOf(r.width, r.height)
            val cells = 21
            val cell = maxOf(1, size / cells)
            val ox = r.x + (r.width - cell * cells) / 2
            val oy = r.y + (r.height - cell * cells) / 2
            for (row in 0 until cells) for (column in 0 until cells) {
                val finder = (row < 7 && column < 7) || (row < 7 && column >= cells - 7) || (row >= cells - 7 && column < 7)
                val on = if (finder) {
                    val rr = if (row >= cells - 7) row - (cells - 7) else row
                    val cc = if (column >= cells - 7) column - (cells - 7) else column
                    rr == 0 || rr == 6 || cc == 0 || cc == 6 || (rr in 2..4 && cc in 2..4)
                } else next(2) == 0
                if (on) g2.fillRect(ox + column * cell, oy + row * cell, cell, cell)
            }
        } else {
            var x = r.x + px(2.0)
            val end = r.x + r.width - px(2.0)
            while (x < end) {
                val w = 1 + next(3)
                if (next(2) == 0) g2.fillRect(x, r.y + px(1.0), minOf(w, end - x), r.height - textHeight - px(1.0))
                x += w
            }
        }
        if (showText) drawText(g2, text, Rectangle(r.x, r.y + r.height - textHeight - px(1.0), r.width, textHeight + px(1.0)), item.num("fontSize", 7.0), 0, "Center", ink)
    }

    /** Panel: çerçeve / arka plan ve içindeki öğeler (konumları panele göre; yüzeyde seçilmez). */
    /** Zengin metnin yaklaşık düz hali (yüzeyde önizleme): etiketler ve RTF denetim sözcükleri atılır. */
    private fun plainRich(text: String): String =
        if (text.trimStart().startsWith("{\\rtf")) {
            text.replace(Regex("""\{\\\*[^{}]*}|\{\\(fonttbl|colortbl|stylesheet)[^{}]*(\{[^{}]*}[^{}]*)*}"""), "")
                .replace(Regex("""\\par[d]?\b"""), "\n").replace(Regex("""\\[a-z]+-?\d* ?"""), "").replace("{", "").replace("}", "").trim()
        } else {
            text.replace(Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE), "\n").replace(Regex("""</?(b|i|u|s|color|size)(=[^>]*)?>""", RegexOption.IGNORE_CASE), "")
        }

    /** Kesik çizgi deseni: `Dash`, `Dot`, `DashDot` (çizgi kalınlığına göre). */
    private fun dashed(width: Float, dash: String?): BasicStroke {
        val w = maxOf(1f, width)
        val pattern = when (dash) {
            "Dash" -> floatArrayOf(4 * w, 2 * w)
            "Dot" -> floatArrayOf(w, 2 * w)
            "DashDot" -> floatArrayOf(4 * w, 2 * w, w, 2 * w)
            else -> return BasicStroke(w)
        }
        return BasicStroke(w, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, pattern, 0f)
    }

    /** Şekil: Core'daki ShapeLayout ile aynı geometri (birim kutuda), kutuya ölçeklenir ve açıyla döndürülür. */
    private fun paintShape(g2: Graphics2D, item: Map<String, Any?>, r: Rectangle) {
        val w = r.width.toDouble()
        val h = r.height.toDouble()
        val sides = item.num("sides", 5.0).toInt().coerceIn(3, 24)
        val path: java.awt.Shape = when (item.text("kind") ?: "Ellipse") {
            "Ellipse" -> java.awt.geom.Ellipse2D.Double(0.0, 0.0, w, h)
            "RoundedRectangle" -> java.awt.geom.RoundRectangle2D.Double(0.0, 0.0, w, h, px(item.num("radius", 3.0)) * 2.0, px(item.num("radius", 3.0)) * 2.0)
            "Triangle" -> polygon(listOf(0.5 to 0.0, 1.0 to 1.0, 0.0 to 1.0), w, h)
            "Diamond" -> polygon(listOf(0.5 to 0.0, 1.0 to 0.5, 0.5 to 1.0, 0.0 to 0.5), w, h)
            "Polygon" -> polygon((0 until sides).map { k -> val a = -Math.PI / 2 + 2 * Math.PI * k / sides; 0.5 + 0.5 * Math.cos(a) to 0.5 + 0.5 * Math.sin(a) }, w, h)
            "Star" -> polygon((0 until sides * 2).map { k ->
                val a = -Math.PI / 2 + Math.PI * k / sides
                val radius = if (k % 2 == 0) 0.5 else 0.2
                0.5 + radius * Math.cos(a) to 0.5 + radius * Math.sin(a)
            }, w, h)
            "Arrow" -> polygon(listOf(0.0 to 0.3, 0.6 to 0.3, 0.6 to 0.0, 1.0 to 0.5, 0.6 to 1.0, 0.6 to 0.7, 0.0 to 0.7), w, h)
            "Cross" -> polygon(listOf(0.35 to 0.0, 0.65 to 0.0, 0.65 to 0.35, 1.0 to 0.35, 1.0 to 0.65, 0.65 to 0.65, 0.65 to 1.0, 0.35 to 1.0, 0.35 to 0.65, 0.0 to 0.65, 0.0 to 0.35, 0.35 to 0.35), w, h)
            else -> java.awt.geom.Rectangle2D.Double(0.0, 0.0, w, h)
        }
        val transform = AffineTransform.getTranslateInstance(r.x.toDouble(), r.y.toDouble()).apply {
            val angle = item.num("angle")
            if (angle != 0.0) rotate(-Math.toRadians(angle), w / 2, h / 2) // saat yönünün tersine
        }
        val shape = transform.createTransformedShape(path)
        color(item.text("fill"))?.let { g2.color = it; g2.fill(shape) }
        if (item.num("borderWidth", 0.5) > 0) {
            g2.color = color(item.text("borderColor") ?: "#000000") ?: Color.BLACK
            g2.stroke = dashed((item.num("borderWidth", 0.5) * zoom * 96 / 72).toFloat(), item.text("dash"))
            g2.draw(shape)
            g2.stroke = BasicStroke(1f)
        }
    }

    private fun polygon(points: List<Pair<Double, Double>>, w: Double, h: Double) = Path2D.Double().apply {
        points.forEachIndexed { i, (x, y) -> if (i == 0) moveTo(x * w, y * h) else lineTo(x * w, y * h) }
        closePath()
    }

    /** Karakter tarağı: hücre başına bir karakter (ifadeler örnek olarak gösterilir). */
    private fun paintComb(g2: Graphics2D, item: Map<String, Any?>, r: Rectangle) {
        val cellW = px(item.num("cellWidth", 5.0)).coerceAtLeast(4)
        val cellH = px(item.num("cellHeight", 6.0)).coerceAtLeast(4)
        val spacing = px(item.num("spacing"))
        val text = display(item.text("text") ?: "")
        g2.font = Font("Helvetica", if (item.flag("bold")) Font.BOLD else Font.PLAIN, maxOf(6, Math.round(item.num("fontSize", 9.0) * zoom * 96.0 / 72.0).toInt()))
        val metrics = g2.fontMetrics
        var x = r.x
        var i = 0
        while (x + cellW <= r.x + r.width) {
            var y = r.y
            while (y + cellH <= r.y + maxOf(r.height, cellH)) {
                if (item.num("borderWidth", 0.5) > 0) {
                    g2.color = color(item.text("borderColor") ?: "#000000") ?: Color.BLACK
                    g2.drawRect(x, y, cellW, cellH)
                }
                text.getOrNull(i)?.let { c ->
                    g2.color = color(item.text("color")) ?: Color.BLACK
                    val s = c.toString()
                    g2.drawString(s, x + (cellW - metrics.stringWidth(s)) / 2, y + (cellH + metrics.ascent - metrics.descent) / 2)
                }
                i++
                y += cellH + spacing
                if (r.height < cellH * 2) break
            }
            x += cellW + spacing
        }
    }

    /** İçindekiler: başlık ve örnek girişler (baskıda yer imlerinden, sayfa numaralı). */
    private fun paintContents(g2: Graphics2D, item: Map<String, Any?>, r: Rectangle) {
        g2.color = JBColor(Color(0xB9BEC7), Color(0xB9BEC7))
        g2.stroke = BasicStroke(1f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, floatArrayOf(2f, 2f), 0f)
        g2.drawRect(r.x, r.y, r.width, r.height)
        g2.stroke = BasicStroke(1f)
        val ink = color(item.text("color")) ?: Color.BLACK
        var y = r.y
        item.text("title")?.takeIf { it.isNotBlank() }?.let { title ->
            val height = px(item.num("titleFontSize", 14.0) * 25.4 / 72 * 1.4)
            drawText(g2, title, Rectangle(r.x, y, r.width, height), item.num("titleFontSize", 14.0), Font.BOLD, "Left", ink)
            y += height
        }
        val line = px(item.num("fontSize", 9.0) * 25.4 / 72 * 1.4).coerceAtLeast(6)
        val leader = item.text("leader") ?: "."
        for ((level, entry) in listOf(0 to "Bookmark 1", 1 to "Bookmark 1.1", 0 to "Bookmark 2")) {
            if (y + line > r.y + r.height) break
            val indent = px(item.num("levelIndent", 5.0) * level)
            val bold = level == 0 && item.flag("boldTopLevel", true)
            val dots = if (leader.isEmpty()) "" else " " + leader.repeat(40)
            drawText(g2, entry + dots, Rectangle(r.x + indent, y, r.width - indent - px(8.0), line), item.num("fontSize", 9.0), if (bold) Font.BOLD else 0, "Left", ink)
            drawText(g2, "${level + 1}", Rectangle(r.x, y, r.width, line), item.num("fontSize", 9.0), if (bold) Font.BOLD else 0, "Right", ink)
            y += line
        }
    }

    /** Çapraz bant öğeleri: başlangıç bandının üstünden bitiş bandının altına (aradaki bantlar boyunca) çizgi / kutu. */
    private fun paintCrossBands(g2: Graphics2D, model: ReportModel, layouts: List<BandLayout>) {
        val items = model.root["crossBandItems"].mutableArr().orEmpty().mapNotNull { it.mutableObj() }
        if (items.isEmpty()) return
        fun find(name: String?): BandLayout? = layouts.firstOrNull { crossBandName(it.ref.slot).equals(name, ignoreCase = true) }
        for (cross in items) {
            val start = find(cross.text("startBand") ?: "ReportHeader") ?: continue
            val end = find(cross.text("endBand") ?: "ReportFooter") ?: continue
            val top = start.top + px(cross.num("startOffset"))
            val bottom = end.top + ((cross["endOffset"] as? Number)?.toDouble()?.let(::px) ?: end.height)
            if (bottom <= top) continue
            val x = left + px(cross.num("x"))
            g2.color = color(cross.text("color") ?: "#000000") ?: Color.BLACK
            g2.stroke = dashed((cross.num("thickness", 0.5) * zoom * 96 / 72).toFloat(), cross.text("dash"))
            if ((cross.text("kind") ?: "Line") == "Box") g2.drawRect(x, top, px(cross.num("width", 20.0)), bottom - top)
            else g2.drawLine(x, top, x, bottom)
            g2.stroke = BasicStroke(1f)
        }
    }

    private fun paintPanel(g2: Graphics2D, item: Map<String, Any?>, r: Rectangle, layout: BandLayout) {
        color(item.text("background"))?.let { g2.color = it; g2.fillRect(r.x, r.y, r.width, r.height) }
        if (item.num("borderWidth") > 0) {
            g2.color = color(item.text("borderColor")) ?: Color.BLACK
            g2.drawRect(r.x, r.y, r.width, r.height)
        } else {
            g2.color = JBColor(Color(0x9AA3AF), Color(0x6B7280))
            g2.stroke = BasicStroke(1f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, floatArrayOf(3f, 3f), 0f)
            g2.drawRect(r.x, r.y, r.width, r.height)
            g2.stroke = BasicStroke(1f)
        }
        for (child in item["items"].mutableArr().orEmpty().mapNotNull { it.mutableObj() }) {
            val placed = LinkedHashMap(child).apply {
                put("x", item.num("x") + child.num("x"))
                put("y", item.num("y") + child.num("y"))
            }
            paintItem(g2, placed, layout)
        }
    }

    /** Sparkline: örnek değerlerle çizgi / alan / çubuk / kazanç-kayıp. */
    private fun paintSparkline(g2: Graphics2D, item: Map<String, Any?>, r: Rectangle) {
        val values = listOf(0.3, 0.6, 0.45, 0.8, 0.55, 0.9, 0.7)
        val ink = color(item.text("color")) ?: Color(0x4E79A7)
        g2.color = ink
        val inner = Rectangle(r.x + px(0.5), r.y + px(0.5), r.width - px(1.0), r.height - px(1.0))
        when (item.text("view") ?: "Line") {
            "Bar", "WinLoss" -> values.forEachIndexed { i, v ->
                val w = maxOf(1, inner.width / values.size)
                val h = if (item.text("view") == "WinLoss") inner.height / 2 else (v * inner.height).toInt()
                val top = if (item.text("view") == "WinLoss" && i % 3 == 2) inner.y + inner.height / 2 else inner.y + inner.height - h
                if (item.text("view") == "WinLoss" && i % 3 == 2) g2.color = color(item.text("negativeColor")) ?: Color(0xE15759)
                g2.fillRect(inner.x + i * w + w / 6, top, maxOf(1, w * 2 / 3), h)
                g2.color = ink
            }
            else -> {
                val xs = values.indices.map { inner.x + it * inner.width / (values.size - 1) }
                val ys = values.map { inner.y + inner.height - (it * inner.height).toInt() }
                if (item.text("view") == "Area") {
                    val polygon = java.awt.Polygon()
                    polygon.addPoint(xs.first(), inner.y + inner.height)
                    xs.indices.forEach { polygon.addPoint(xs[it], ys[it]) }
                    polygon.addPoint(xs.last(), inner.y + inner.height)
                    g2.color = Color(ink.red, ink.green, ink.blue, 90)
                    g2.fillPolygon(polygon)
                    g2.color = ink
                }
                g2.stroke = BasicStroke(maxOf(1f, item.num("lineWidth", 1.0).toFloat()))
                for (i in 1 until values.size) g2.drawLine(xs[i - 1], ys[i - 1], xs[i], ys[i])
                g2.stroke = BasicStroke(1f)
            }
        }
    }

    /** Gösterge: yarım daire (ibre) ya da yatay çubuk; aralık renkleri ve değer metni. */
    private fun paintGauge(g2: Graphics2D, item: Map<String, Any?>, r: Rectangle) {
        val ink = color(item.text("color")) ?: Color(0x4E79A7)
        val track = JBColor(Color(0xE5E7EB), Color(0x4B5563))
        if (item.text("kind") == "Linear") {
            val bar = Rectangle(r.x + px(1.0), r.y + r.height / 3, r.width - px(2.0), maxOf(2, r.height / 3))
            g2.color = track
            g2.fillRect(bar.x, bar.y, bar.width, bar.height)
            g2.color = ink
            g2.fillRect(bar.x, bar.y, bar.width * 3 / 5, bar.height)
        } else {
            val size = minOf(r.width, r.height * 2) - px(2.0)
            val ox = r.x + (r.width - size) / 2
            val oy = r.y + px(1.0)
            g2.stroke = BasicStroke(maxOf(2f, size / 8f))
            g2.color = track
            g2.drawArc(ox, oy, size, size, 0, 180)
            g2.color = ink
            g2.drawArc(ox, oy, size, size, 72, 108)
            g2.stroke = BasicStroke(1.5f)
            val cx = ox + size / 2
            val cy = oy + size / 2
            g2.color = JBColor.foreground()
            g2.drawLine(cx, cy, cx + (size / 2.4 * Math.cos(Math.toRadians(72.0))).toInt(), cy - (size / 2.4 * Math.sin(Math.toRadians(72.0))).toInt())
            g2.stroke = BasicStroke(1f)
        }
        if (item.flag("showValue", true))
            drawText(g2, display(item.text("value") ?: ""), Rectangle(r.x, r.y + r.height * 2 / 3, r.width, r.height / 3), item.num("fontSize", 8.0), Font.BOLD, "Center", color(item.text("textColor")) ?: JBColor.foreground())
    }

    /** Öğenin değerleri, adlı biçimin (styles) değerleri altında: yüzey çalışma zamanı gibi görünsün. */
    private fun styled(item: Map<String, Any?>): Map<String, Any?> {
        val style = item.text("style")?.let { name ->
            host.model?.root?.get("styles").mutableObj()?.entries?.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value.mutableObj()
        } ?: return item
        return LinkedHashMap(style).apply { item.forEach { (k, value) -> if (value != null) put(k, value) } }
    }

    private fun paintText(g2: Graphics2D, item: Map<String, Any?>, r: Rectangle) {
        val v = styled(item)
        color(v.text("background"))?.let { g2.color = it; g2.fillRect(r.x, r.y, r.width, r.height) }
        val border = (v["borderWidth"] as? Number)?.toDouble()?.let { it > 0 } ?: false
        if (border) {
            g2.color = color(v.text("borderColor")) ?: Color.BLACK
            g2.drawRect(r.x, r.y, r.width, r.height)
        } else {
            g2.color = JBColor(Color(0xB9BEC7), Color(0xB9BEC7))
            g2.stroke = BasicStroke(1f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, floatArrayOf(2f, 2f), 0f)
            g2.drawRect(r.x, r.y, r.width, r.height)
            g2.stroke = BasicStroke(1f)
        }
        val text = item.text("text") ?: ""
        val style = (if (v.flag("bold")) Font.BOLD else 0) or (if (v.flag("italic")) Font.ITALIC else 0)
        val bound = BOUND_FIELD.containsMatchIn(text)
        drawText(g2, display(text), r, v.num("fontSize", 9.0), style, v.text("align") ?: "Left", color(v.text("color")) ?: Color.BLACK)
        if (item["rules"].mutableArr()?.isNotEmpty() == true) {
            // Biçimlendirme kuralı işareti (sol alt)
            g2.color = JBColor(Color(0x8A5CF6), Color(0xA78BFA))
            g2.font = Font(Font.SANS_SERIF, Font.BOLD, JBUI.scale(9))
            g2.drawString("ƒ", r.x + JBUI.scale(2), r.y + r.height - JBUI.scale(2))
        }
        if (bound) {
            // Bağlı alan işareti (DevExpress'teki sarı köşe)
            g2.color = JBColor(Color(0xE5B23A), Color(0xE5B23A))
            val size = JBUI.scale(6)
            g2.fillRect(r.x + r.width - size, r.y, size, size)
        }
    }

    private fun paintTable(g2: Graphics2D, item: Map<String, Any?>, r: Rectangle) {
        val columns = item["columns"].mutableArr()?.mapNotNull { (it as? Number)?.toDouble() }?.takeIf { it.isNotEmpty() } ?: listOf(item.num("width", 60.0))
        val scale = minOf(1.0, item.num("width", 60.0) / columns.sum())
        val rows = item["rows"].mutableArr().orEmpty().mapNotNull { it.mutableObj() }
        val heights = rows.map { px(it.num("height", 6.0)) }
        // Üstteki satırdan sarkan hücreler (RowSpan): sütun → kalan satır sayısı.
        val occupied = IntArray(columns.size)
        fun columnX(column: Int) = r.x + px(columns.take(column).sum() * scale)
        var y = r.y
        for ((index, row) in rows.withIndex()) {
            val height = heights[index]
            val header = row.flag("header")
            // Satırın arka planı yalnızca üstten sarkan hücrelerin olmadığı sütunlarda.
            fun fillRow(fill: Color) {
                g2.color = fill
                for (c in columns.indices) if (occupied[c] == 0) g2.fillRect(columnX(c), y, columnX(c + 1) - columnX(c), height)
            }
            color(row.text("background"))?.let(::fillRow)
            if (header) fillRow(JBColor(Color(0xEEF1F5), Color(0xEEF1F5)))
            var column = 0
            for (cell in row["cells"].mutableArr().orEmpty().mapNotNull { it.mutableObj() }) {
                while (column < columns.size && occupied[column] > 0) column++
                if (column >= columns.size) break
                val span = maxOf(1, cell.num("colSpan", 1.0).toInt()).coerceAtMost(columns.size - column)
                val rowSpan = maxOf(1, cell.num("rowSpan", 1.0).toInt()).coerceAtMost(rows.size - index)
                val x = columnX(column)
                val w = columnX(column + span) - x
                val h = heights.drop(index).take(rowSpan).sum()
                if (rowSpan > 1) {
                    // Kaplanan satırların arka planı hücrenin altında kalmasın.
                    g2.color = Color.WHITE
                    g2.fillRect(x, y, w, h)
                    color(cell.text("background") ?: row.text("background"))?.let { g2.color = it; g2.fillRect(x, y, w, h) }
                    for (c in column until column + span) occupied[c] = rowSpan
                } else {
                    color(cell.text("background"))?.let { g2.color = it; g2.fillRect(x, y, w, h) }
                }
                g2.color = Color(0x404040)
                g2.drawRect(x, y, w, h)
                val bold = cell["bold"] as? Boolean ?: (header || row.flag("bold"))
                drawText(g2, display(cell.text("text") ?: ""), Rectangle(x, y, w, h), item.num("fontSize", 9.0), if (bold) Font.BOLD else 0,
                    cell.text("align") ?: "Left", color(cell.text("color")) ?: Color.BLACK)
                column += span
            }
            for (c in occupied.indices) if (occupied[c] > 0) occupied[c]--
            if (row.flag("repeat")) {
                g2.color = JBColor(Color(0x1F5FAF), Color(0x1F5FAF))
                g2.font = g2.font.deriveFont(JBUI.scale(9).toFloat())
                g2.drawString("↻ per row", r.x + r.width + JBUI.scale(3), y + height - JBUI.scale(3))
            }
            y += height
        }
    }

    private fun matrixSummary(item: Map<String, Any?>): String {
        fun names(key: String) = item[key].mutableArr().orEmpty().mapNotNull { it.mutableObj()?.text("field") }.joinToString(", ").ifEmpty { "-" }
        val measures = item["measures"].mutableArr().orEmpty().mapNotNull { it.mutableObj() }
            .joinToString(", ") { "${it.text("aggregate") ?: "Count"}(${it.text("field") ?: ""})" }.ifEmpty { "Count()" }
        return "rows: ${names("rows")}  ×  columns: ${names("columns")}  ·  $measures"
    }

    /** Grafik: türüne göre örnek çizim + başlık ve kategori/seri özeti. */
    private fun paintChart(g2: Graphics2D, item: Map<String, Any?>, r: Rectangle) {
        g2.color = JBColor(Color(0xFAFBFC), Color(0x2B2D30))
        g2.fillRect(r.x, r.y, r.width, r.height)
        g2.color = JBColor(Color(0xB9BEC7), Color(0x5A5D63))
        g2.drawRect(r.x, r.y, r.width, r.height)
        val palette = listOf(Color(0x4E79A7), Color(0xF28E2B), Color(0xE15759), Color(0x76B7B2), Color(0x59A14F))
        val inner = Rectangle(r.x + r.width / 8, r.y + r.height / 5, r.width * 3 / 4, r.height * 3 / 5)
        val values = listOf(0.55, 0.85, 0.4, 0.7, 0.3)
        when (item.text("kind") ?: "Column") {
            "Pie", "Doughnut" -> {
                val size = minOf(inner.width, inner.height)
                var angle = 90
                values.forEachIndexed { i, v ->
                    val sweep = if (i == values.lastIndex) 450 - angle else (v / values.sum() * 360).toInt()
                    g2.color = palette[i]
                    g2.fillArc(inner.x + (inner.width - size) / 2, inner.y + (inner.height - size) / 2, size, size, angle, -sweep)
                    angle -= sweep
                }
                if (item.text("kind") == "Doughnut") {
                    g2.color = JBColor(Color(0xFAFBFC), Color(0x2B2D30))
                    g2.fillOval(inner.x + (inner.width - size / 2) / 2, inner.y + (inner.height - size / 2) / 2, size / 2, size / 2)
                }
            }
            "Line", "Area" -> {
                g2.color = palette[0]
                g2.stroke = BasicStroke(JBUI.scale(2).toFloat())
                val xs = values.indices.map { inner.x + it * inner.width / (values.size - 1) }
                val ys = values.map { inner.y + inner.height - (it * inner.height).toInt() }
                for (i in 1 until values.size) g2.drawLine(xs[i - 1], ys[i - 1], xs[i], ys[i])
                g2.stroke = BasicStroke(1f)
            }
            "Bar" -> values.forEachIndexed { i, v ->
                g2.color = palette[0]
                val h = inner.height / values.size
                g2.fillRect(inner.x, inner.y + i * h + h / 6, (v * inner.width).toInt(), h * 2 / 3)
            }
            else -> values.forEachIndexed { i, v ->
                g2.color = palette[0]
                val w = inner.width / values.size
                val h = (v * inner.height).toInt()
                g2.fillRect(inner.x + i * w + w / 6, inner.y + inner.height - h, w * 2 / 3, h)
            }
        }
        val series = item["series"].mutableArr().orEmpty().mapNotNull { it.mutableObj()?.text("value") }.joinToString(", ").ifEmpty { "Count()" }
        val category = item.text("category")?.takeIf { it.isNotBlank() } ?: "(no category)"
        g2.color = JBColor.foreground()
        g2.font = Font(Font.SANS_SERIF, Font.BOLD, JBUI.scale(10))
        g2.drawString(item.text("title") ?: "Chart", r.x + JBUI.scale(4), r.y + JBUI.scale(12))
        g2.font = Font(Font.SANS_SERIF, Font.PLAIN, JBUI.scale(9))
        g2.drawString("$category  →  $series", r.x + JBUI.scale(4), r.y + r.height - JBUI.scale(4))
    }

    /** Görüntü: sabit veri (base64 / data: / raporun görüntüsü) çözülebiliyorsa yerleşimine göre çizilir, değilse yer tutucu. */
    private fun paintImage(g2: Graphics2D, item: Map<String, Any?>, r: Rectangle) {
        val source = item.text("source")?.takeIf { it.isNotBlank() }
        val image = if (source == null) decodedImage(item.text("data")) else null
        if (image == null) {
            placeholder(g2, r, "Picture", source ?: if (item.text("data").isNullOrBlank()) "(no image)" else "(unreadable image)")
            return
        }
        val naturalW = image.width * zoom
        val naturalH = image.height * zoom
        val fit = minOf(r.width / naturalW, r.height / naturalH)
        val (w, h) = when (item.text("sizing") ?: "Zoom") {
            "Stretch" -> r.width.toDouble() to r.height.toDouble()
            "Normal" -> naturalW to naturalH
            "Squeeze" -> if (fit < 1) naturalW * fit to naturalH * fit else naturalW to naturalH
            else -> naturalW * fit to naturalH * fit
        }
        val x = when (item.text("align") ?: "Center") { "Left" -> 0.0; "Right" -> r.width - w; else -> (r.width - w) / 2 }
        val y = when (item.text("verticalAlign") ?: "Middle") { "Top" -> 0.0; "Bottom" -> r.height - h; else -> (r.height - h) / 2 }
        val clip = g2.clip
        g2.clipRect(r.x, r.y, r.width, r.height)
        g2.drawImage(image, (r.x + x).toInt(), (r.y + y).toInt(), maxOf(1, w.toInt()), maxOf(1, h.toInt()), null)
        g2.clip = clip
        g2.color = JBColor(Color(0xB9BEC7), Color(0xB9BEC7))
        g2.drawRect(r.x, r.y, r.width, r.height)
    }

    private val imageCache = HashMap<String, java.awt.image.BufferedImage?>()

    /** base64, `data:image/...;base64,` ya da raporun `images` sözlüğündeki ad → görüntü (önbellekli). */
    private fun decodedImage(data: String?): java.awt.image.BufferedImage? {
        if (data.isNullOrBlank()) return null
        val named = host.model?.root?.get("images").mutableObj()?.entries?.firstOrNull { it.key.equals(data.trim(), ignoreCase = true) }?.value as? String
        val text = (named ?: data).trim().let { if (it.startsWith("data:", ignoreCase = true)) it.substringAfter(',') else it }
        return imageCache.getOrPut(text) {
            try {
                javax.imageio.ImageIO.read(java.io.ByteArrayInputStream(java.util.Base64.getMimeDecoder().decode(text)))
            } catch (e: Exception) {
                null
            }
        }
    }

    private fun placeholder(g2: Graphics2D, r: Rectangle, title: String, detail: String) {
        g2.color = JBColor(Color(0xF5F7FA), Color(0xF5F7FA))
        g2.fillRect(r.x, r.y, r.width, r.height)
        g2.color = JBColor(Color(0x8A93A0), Color(0x8A93A0))
        g2.stroke = BasicStroke(1f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, floatArrayOf(4f, 3f), 0f)
        g2.drawRect(r.x, r.y, r.width, r.height)
        g2.stroke = BasicStroke(1f)
        drawText(g2, "$title: $detail", r, 8.0, Font.ITALIC, "Left", JBColor(Color(0x555B66), Color(0x555B66)))
    }

    private fun drawText(g2: Graphics2D, text: String, r: Rectangle, sizePt: Double, style: Int, align: String, color: Color) {
        g2.color = color
        g2.font = Font("Helvetica", style, maxOf(6, Math.round(sizePt * zoom * 96.0 / 72.0).toInt()))
        val metrics = g2.fontMetrics
        val padding = px(0.5)
        val clip = g2.clip
        g2.clipRect(r.x, r.y, r.width, maxOf(r.height, metrics.height))
        var y = r.y + padding + metrics.ascent
        for (line in text.split('\n')) {
            val w = metrics.stringWidth(line)
            val x = when (align) {
                "Right" -> r.x + r.width - padding - w
                "Center" -> r.x + (r.width - w) / 2
                else -> r.x + padding
            }
            g2.drawString(line, x, y)
            y += metrics.height
            if (y - metrics.ascent > r.y + maxOf(r.height, metrics.height)) break
        }
        g2.clip = clip
    }

    private fun paintSelection(g2: Graphics2D, item: Map<String, Any?>, layout: BandLayout, primary: Boolean) {
        val r = bounds(item, layout)
        g2.color = JBColor(Color(0x2F7BEE), Color(0x4A8FF5))
        g2.stroke = BasicStroke(if (primary) 2f else 1f)
        g2.drawRect(r.x - 1, r.y - 1, r.width + 2, maxOf(r.height, 2) + 2)
        g2.stroke = BasicStroke(1f)
        if (primary) {
            // Smart tag: öğenin sağ üst köşesinin dışında küçük ok
            val tag = smartTagBounds(r)
            g2.color = Color.WHITE
            g2.fillRect(tag.x, tag.y, tag.width, tag.height)
            g2.color = JBColor(Color(0x2F7BEE), Color(0x4A8FF5))
            g2.drawRect(tag.x, tag.y, tag.width, tag.height)
            g2.font = Font(Font.SANS_SERIF, Font.BOLD, JBUI.scale(10))
            g2.drawString("▸", tag.x + JBUI.scale(3), tag.y + tag.height - JBUI.scale(3))
            val h = handle(r)
            g2.color = Color.WHITE
            g2.fillRect(h.x, h.y, h.width, h.height)
            g2.color = JBColor(Color(0x2F7BEE), Color(0x4A8FF5))
            g2.drawRect(h.x, h.y, h.width, h.height)
        }
    }

    private fun smartTagBounds(r: Rectangle): Rectangle {
        val size = JBUI.scale(13)
        return Rectangle(r.x + r.width + JBUI.scale(4), r.y - 1, size, size)
    }

    private fun handle(r: Rectangle): Rectangle {
        val size = JBUI.scale(8)
        return Rectangle(r.x + r.width - size / 2, r.y + maxOf(r.height, 2) - size / 2, size, size)
    }

    private fun color(hex: String?): Color? {
        if (hex.isNullOrBlank()) return null
        return runCatching { Color.decode(if (hex.startsWith("#")) hex else "#$hex") }.getOrNull()
    }

    // ============================================================ fare

    private fun layoutAt(p: Point): BandLayout? = layouts().firstOrNull { p.y >= it.headerTop && p.y <= it.top + it.height + JBUI.scale(4) }

    private fun itemAt(layout: BandLayout, p: Point): MutableMap<String, Any?>? =
        ReportModel.items(layout.ref.band).mapNotNull { it.mutableObj() }.lastOrNull {
            val r = bounds(it, layout)
            r.grow(JBUI.scale(2), JBUI.scale(2))
            r.contains(p)
        }

    private fun nearBandBottom(layout: BandLayout, p: Point) = layout.height > 0 && Math.abs(p.y - (layout.top + layout.height)) <= JBUI.scale(4)

    private fun press(e: MouseEvent) {
        requestFocusInWindow()
        val layout = layoutAt(e.point)
        if (layout == null) {
            select(null, null)
            return
        }

        dragStart = e.point
        dragNow = e.point
        dragged = false
        mode = Mode.None
        val primary = selectedItem?.takeIf { layout.ref.slot == selectedSlot }
        val additive = e.isShiftDown || e.isMetaDown || e.isControlDown
        if (primary != null && e.button == MouseEvent.BUTTON1 && smartTagBounds(bounds(primary, layout)).contains(e.point)) {
            host.smartTag(primary, e.x, e.y)
            return
        }
        when {
            e.y < layout.top -> {
                if (e.x < left + JBUI.scale(16)) toggleCollapsed(layout.ref.slot)
                select(layout.ref.slot, null)
            }
            primary != null && handle(bounds(primary, layout)).also { it.grow(JBUI.scale(2), JBUI.scale(2)) }.contains(e.point) -> {
                mode = Mode.Resize
                originals = mapOf(primary to doubleArrayOf(primary.num("x"), primary.num("y"), primary.num("width", 30.0), primary.num("height", 6.0)))
            }
            nearBandBottom(layout, e.point) -> {
                select(layout.ref.slot, null)
                mode = Mode.BandHeight
                bandOriginal = layout.ref.band.num("height", 10.0)
            }
            else -> {
                val item = itemAt(layout, e.point)
                when {
                    item == null -> {
                        if (!additive) select(layout.ref.slot, null)
                        mode = Mode.Marquee
                    }
                    additive && layout.ref.slot == selectedSlot -> {
                        if (selection.any { it === item }) selection.removeIf { it === item } else selection.add(item)
                        afterSelection()
                    }
                    else -> {
                        if (layout.ref.slot != selectedSlot || selection.none { it === item }) select(layout.ref.slot, item)
                        else { selection.removeIf { it === item }; selection.add(item); afterSelection() } // birincil yap
                        mode = Mode.Move
                        originals = selection.associateWith { doubleArrayOf(it.num("x"), it.num("y"), it.num("width", 30.0), it.num("height", 6.0)) }
                    }
                }
            }
        }

        if (e.isPopupTrigger) popup(e, layout)
    }

    private fun snap(value: Double, e: MouseEvent): Double = if (e.isAltDown || !options.snap) mm(value) else snapped(value)

    /** Yapışma adımına yuvarlar (mm, 0,1 hassasiyet). */
    private fun snapped(value: Double): Double = mm(Math.round(value / options.snapStep) * options.snapStep)

    private fun drag(e: MouseEvent) {
        if (mode == Mode.None) return
        dragNow = e.point
        if (!dragged && Math.abs(e.x - dragStart.x) + Math.abs(e.y - dragStart.y) < JBUI.scale(3)) return
        dragged = true
        val model = host.model ?: return
        val dx = toMm(e.x - dragStart.x)
        val dy = toMm(e.y - dragStart.y)
        when (mode) {
            Mode.Move -> {
                originals.forEach { (item, o) ->
                    item["x"] = snap(o[0] + dx, e).coerceIn(0.0, maxOf(0.0, model.contentWidth - o[2]))
                    item["y"] = snap(o[1] + dy, e).coerceAtLeast(0.0)
                }
                if (e.isAltDown) {
                    guidesX = emptyList()
                    guidesY = emptyList()
                } else {
                    smartSnap(model)
                }
            }
            Mode.Resize -> originals.forEach { (item, o) ->
                item["width"] = snap(o[2] + dx, e).coerceIn(1.0, maxOf(1.0, model.contentWidth - o[0]))
                item["height"] = snap(o[3] + dy, e).coerceAtLeast(if (item.text("type") == "line") 0.0 else 1.0)
            }
            Mode.BandHeight -> selectedSlot?.let { model.band(it) }?.band?.let { it["height"] = snap(bandOriginal + dy, e).coerceAtLeast(0.0) }
            Mode.Marquee, Mode.None -> Unit
        }
        if (mode != Mode.Marquee) {
            revalidate()
            host.selectionChanged()
            updateStatus()
        }
        repaint()
    }

    private fun release(e: MouseEvent) {
        if (mode == Mode.Marquee && dragged) {
            val layout = layoutAt(dragStart)
            if (layout != null) {
                val area = Rectangle(dragStart).apply { add(e.point) }
                if (layout.ref.slot != selectedSlot) select(layout.ref.slot, null)
                ReportModel.items(layout.ref.band).mapNotNull { it.mutableObj() }
                    .filter { area.intersects(bounds(it, layout)) && selection.none { s -> s === it } }
                    .forEach(selection::add)
                afterSelection()
            }
        } else if (dragged) {
            host.changed(when (mode) {
                Mode.Move -> "Move"
                Mode.Resize -> "Resize"
                Mode.BandHeight -> "Band height"
                else -> "Edit"
            })
        }
        mode = Mode.None
        dragged = false
        guidesX = emptyList()
        guidesY = emptyList()
        repaint()
        if (e.isPopupTrigger) layoutAt(e.point)?.let { popup(e, it) }
    }

    private fun hover(e: MouseEvent) {
        val layout = layoutAt(e.point)
        // Durum çubuğu: seçimin yanında imlecin bant içindeki yeri (mm).
        pointer = if (layout != null && e.y >= layout.top && e.x >= left) {
            "${layout.ref.label}  ${ReportJson.number(mm(toMm(e.x - left)))}, ${ReportJson.number(mm(toMm(e.y - layout.top)))} mm"
        } else {
            null
        }
        publishStatus()
        val primary = selectedItem?.takeIf { layout?.ref?.slot == selectedSlot }
        cursor = when {
            layout == null -> Cursor.getDefaultCursor()
            e.y < layout.top -> Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
            primary != null && handle(bounds(primary, layout)).contains(e.point) -> Cursor.getPredefinedCursor(Cursor.SE_RESIZE_CURSOR)
            nearBandBottom(layout, e.point) -> Cursor.getPredefinedCursor(Cursor.S_RESIZE_CURSOR)
            itemAt(layout, e.point) != null -> Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR)
            else -> Cursor.getDefaultCursor()
        }
    }

    /** Seçimin durum metni ve imlecin yeri. */
    private var statusText = "Report"
    private var pointer: String? = null

    private fun publishStatus() = host.status(pointer?.let { "$statusText      ⌖ $it" } ?: statusText)

    private fun updateStatus() {
        val band = selectedSlot?.let { host.model?.band(it) }
        val item = selectedItem
        statusText = (when {
            item != null -> {
                val name = item.text("name") ?: (item.text("type") ?: "text")
                val many = if (selection.size > 1) "  (${selection.size} selected)" else ""
                "$name in ${band?.label}   X ${ReportJson.number(item.num("x"))}  Y ${ReportJson.number(item.num("y"))}  W ${ReportJson.number(item.num("width", 30.0))}  H ${ReportJson.number(item.num("height", 6.0))} mm$many"
            }
            band != null -> "${band.label}   height ${ReportJson.number(band.band.num("height", 10.0))} mm"
            else -> "Report"
        })
        publishStatus()
    }

    // ============================================================ öğe işlemleri

    /** Bandın içinde (mm) yeni öğe; bant verilmezse seçili bant ya da detay. */
    fun addItem(type: String, slot: String? = null, x: Double = 0.0, y: Double = 0.0, text: String? = null) {
        val model = host.model ?: return
        val band = (slot ?: selectedSlot)?.let { model.band(it) } ?: model.band("detail") ?: model.bands().firstOrNull() ?: return
        val item = ReportModel.newItem(type, mm(x), mm(y), model.contentWidth)
        if (text != null) {
            item["text"] = text
            item["width"] = 30.0
        }
        ReportModel.items(band.band).add(item)
        select(band.slot, item)
        host.changed("Add $type")
    }

    /** Tek satırlık tablo (alanlar bırakılınca): sütunlar eşit, öğenin genişliği yetmezse kenar boşluğuna kadar. */
    fun addTable(slot: String, x: Double, y: Double, cells: List<String>, bold: Boolean) {
        val model = host.model ?: return
        val band = model.band(slot) ?: return
        if (cells.isEmpty()) return
        val width = mm(minOf(model.contentWidth - x, cells.size * 35.0)).coerceAtLeast(10.0)
        val column = mm(width / cells.size)
        val item = linkedMapOf<String, Any?>(
            "type" to "table", "x" to mm(x), "y" to mm(y), "width" to width, "height" to 6.0,
            "columns" to ArrayList<Any?>(List(cells.size) { column }),
            "rows" to arrayListOf<Any?>(linkedMapOf<String, Any?>("header" to bold, "bold" to bold, "cells" to ArrayList<Any?>(cells.map { linkedMapOf<String, Any?>("text" to it) }))),
        )
        ReportModel.items(band.band).add(item)
        select(slot, item)
        host.changed(if (bold) "Add captions" else "Add fields")
    }

    fun deleteSelected() {
        val band = selectedSlot?.let { host.model?.band(it) } ?: return
        if (selection.isEmpty()) return
        val removed = selection.toList()
        ReportModel.items(band.band).removeIf { item -> removed.any { it === item } }
        select(band.slot, null)
        host.changed("Delete")
    }

    fun duplicateSelected() {
        val band = selectedSlot?.let { host.model?.band(it) } ?: return
        if (selection.isEmpty()) return
        val copies = selection.mapNotNull { ReportModel.deepCopy(it).mutableObj() }
        copies.forEach {
            it["x"] = mm(it.num("x") + 2)
            it["y"] = mm(it.num("y") + 2)
            ReportModel.items(band.band).add(it)
        }
        selection.clear()
        selection.addAll(copies)
        afterSelection()
        host.changed("Duplicate")
    }

    /** Panoya kopyalar: öğelerin JSON'u (önekli; başka rapora ya da başka banda yapıştırılabilir). */
    fun copySelected(): Boolean {
        if (selection.isEmpty()) return false
        CopyPasteManager.getInstance().setContents(StringSelection(CLIPBOARD_PREFIX + ReportJson.write(ArrayList<Any?>(selection))))
        copiedFrom = selectedSlot
        return true
    }

    fun cutSelected() {
        if (copySelected()) deleteSelected()
    }

    /** Panodaki öğeleri banda yapıştırır; aynı banda yapıştırılırsa 2 mm kaydırılır. */
    fun paste(slot: String? = null) {
        val model = host.model ?: return
        val target = slot ?: selectedSlot ?: "detail"
        val band = model.band(target) ?: return
        val text = CopyPasteManager.getInstance().getContents<String>(DataFlavor.stringFlavor) ?: return
        if (!text.startsWith(CLIPBOARD_PREFIX)) return
        val items = ReportModel.deepCopy(runCatching { Json.parse(text.removePrefix(CLIPBOARD_PREFIX)) }.getOrNull()).mutableArr()
            ?.mapNotNull { it.mutableObj() }.orEmpty()
        if (items.isEmpty()) return
        val offset = if (target == copiedFrom) 2.0 else 0.0
        items.forEach {
            it["x"] = mm(it.num("x") + offset)
            it["y"] = mm(it.num("y") + offset)
            ReportModel.items(band.band).add(it)
        }
        copiedFrom = target
        selectedSlot = target
        selection.clear()
        selection.addAll(items)
        afterSelection()
        host.changed("Paste")
    }

    fun selectAll() {
        val band = selectedSlot?.let { host.model?.band(it) } ?: return
        selection.clear()
        ReportModel.items(band.band).mapNotNull { it.mutableObj() }.forEach(selection::add)
        afterSelection()
    }

    /**
     * Akıllı hizalama: seçimin kenarları / ortası, banttaki diğer öğelerin kenarlarına / ortalarına ya da bandın kenarlarına
     * birkaç piksel yakınsa oraya oturur; eşleşen çizgiler [paintGuides] ile gösterilir (Alt: kapalı).
     */
    private fun smartSnap(model: ReportModel) {
        val band = selectedSlot?.let { model.band(it) }?.band ?: return
        val moving = selection.toList()
        if (moving.isEmpty()) return
        val others = ReportModel.items(band).mapNotNull { it.mutableObj() }.filter { o -> moving.none { it === o } }
        val tolerance = toMm(JBUI.scale(5))
        fun w(i: Map<String, Any?>) = i.num("width", 30.0)
        fun h(i: Map<String, Any?>) = i.num("height", 6.0)
        val xs = others.flatMap { listOf(it.num("x"), it.num("x") + w(it) / 2, it.num("x") + w(it)) } + listOf(0.0, model.contentWidth / 2, model.contentWidth)
        val ys = others.flatMap { listOf(it.num("y"), it.num("y") + h(it) / 2, it.num("y") + h(it)) } + listOf(0.0, band.num("height", 10.0))

        /** Kenarlardan (sol, orta, sağ) en yakın aday: (kaydırma, çizgi) ya da yok. */
        fun best(edges: List<Double>, candidates: List<Double>): Pair<Double, Double>? =
            edges.flatMap { edge -> candidates.map { c -> (c - edge) to c } }.filter { Math.abs(it.first) <= tolerance }.minByOrNull { Math.abs(it.first) }

        val left = moving.minOf { it.num("x") }
        val right = moving.maxOf { it.num("x") + w(it) }
        val top = moving.minOf { it.num("y") }
        val bottom = moving.maxOf { it.num("y") + h(it) }
        val bx = best(listOf(left, (left + right) / 2, right), xs)
        val by = best(listOf(top, (top + bottom) / 2, bottom), ys)
        bx?.let { (shift, _) -> moving.forEach { it["x"] = mm((it.num("x") + shift).coerceIn(0.0, maxOf(0.0, model.contentWidth - w(it)))) } }
        by?.let { (shift, _) -> moving.forEach { it["y"] = mm((it.num("y") + shift).coerceAtLeast(0.0)) } }

        // Oturduktan sonra çakışan bütün çizgiler (birden çok kenar aynı anda eşleşebilir).
        val nl = moving.minOf { it.num("x") }
        val nr = moving.maxOf { it.num("x") + w(it) }
        val nt = moving.minOf { it.num("y") }
        val nb = moving.maxOf { it.num("y") + h(it) }
        guidesX = if (bx == null) emptyList() else xs.filter { c -> listOf(nl, (nl + nr) / 2, nr).any { Math.abs(it - c) < 0.05 } }.distinct()
        guidesY = if (by == null) emptyList() else ys.filter { c -> listOf(nt, (nt + nb) / 2, nb).any { Math.abs(it - c) < 0.05 } }.distinct()
    }

    private fun paintGuides(g2: Graphics2D, layout: BandLayout, width: Int) {
        if (guidesX.isEmpty() && guidesY.isEmpty()) return
        g2.color = JBColor(Color(0xD946EF), Color(0xE879F9))
        g2.stroke = BasicStroke(1f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, floatArrayOf(4f, 2f), 0f)
        for (x in guidesX) g2.drawLine(left + px(x), layout.top, left + px(x), layout.top + layout.height)
        for (y in guidesY) g2.drawLine(left, layout.top + px(y), left + width, layout.top + px(y))
        g2.stroke = BasicStroke(1f)
    }

    /** Hizalama (birincil öğe ölçüt: DevExpress'te olduğu gibi son seçilen). */
    fun align(kind: AlignKind) {
        val model = host.model ?: return
        val anchor = selectedItem ?: return
        val others = selection.filter { it !== anchor }
        fun w(i: Map<String, Any?>) = i.num("width", 30.0)
        fun h(i: Map<String, Any?>) = i.num("height", 6.0)
        val single = kind in setOf(AlignKind.CenterInBand, AlignKind.CenterVerticallyInBand, AlignKind.AlignToGrid)
        if (others.isEmpty() && !single) return
        if (kind in setOf(AlignKind.SpaceAcross, AlignKind.SpaceDown, AlignKind.RemoveHorizontalSpace, AlignKind.RemoveVerticalSpace)) {
            spacing(kind)
            return
        }
        val bandHeight = selectedSlot?.let { model.band(it) }?.band?.num("height", 10.0) ?: 0.0
        val targets = if (single) selection else others
        for (item in targets) {
            when (kind) {
                AlignKind.Lefts -> item["x"] = anchor.num("x")
                AlignKind.Centers -> item["x"] = mm(anchor.num("x") + w(anchor) / 2 - w(item) / 2)
                AlignKind.Rights -> item["x"] = mm(anchor.num("x") + w(anchor) - w(item))
                AlignKind.Tops -> item["y"] = anchor.num("y")
                AlignKind.Middles -> item["y"] = mm(anchor.num("y") + h(anchor) / 2 - h(item) / 2)
                AlignKind.Bottoms -> item["y"] = mm(anchor.num("y") + h(anchor) - h(item))
                AlignKind.SameWidth -> item["width"] = w(anchor)
                AlignKind.SameHeight -> item["height"] = h(anchor)
                AlignKind.SameSize -> { item["width"] = w(anchor); item["height"] = h(anchor) }
                AlignKind.CenterInBand -> item["x"] = mm((model.contentWidth - w(item)) / 2)
                AlignKind.CenterVerticallyInBand -> item["y"] = mm(((bandHeight - h(item)) / 2).coerceAtLeast(0.0))
                AlignKind.AlignToGrid -> {
                    item["x"] = snapped(item.num("x"))
                    item["y"] = snapped(item.num("y"))
                }
                else -> Unit
            }
        }
        host.changed("Align ${kind.name}")
        afterSelection()
    }

    /**
     * Aralık komutları (DevExpress'teki Horizontal / Vertical Spacing): eşit aralık (uçlar yerinde) ya da aralığı kaldır
     * (ilk öğeden başlayıp yan yana / alt alta). En az iki öğe.
     */
    private fun spacing(kind: AlignKind) {
        if (selection.size < 2) return
        val horizontal = kind == AlignKind.SpaceAcross || kind == AlignKind.RemoveHorizontalSpace
        val position = if (horizontal) "x" else "y"
        val size = if (horizontal) "width" else "height"
        val sorted = selection.sortedBy { it.num(position) }
        val total = sorted.sumOf { it.num(size, if (horizontal) 30.0 else 6.0) }
        val start = sorted.first().num(position)
        val end = sorted.last().num(position) + sorted.last().num(size, if (horizontal) 30.0 else 6.0)
        val gap = if (kind == AlignKind.SpaceAcross || kind == AlignKind.SpaceDown) ((end - start - total) / (sorted.size - 1)).coerceAtLeast(0.0) else 0.0
        var cursor = start
        for (item in sorted) {
            item[position] = mm(cursor)
            cursor += item.num(size, if (horizontal) 30.0 else 6.0) + gap
        }
        host.changed("Spacing ${kind.name}")
        afterSelection()
    }

    private fun order(front: Boolean) {
        val band = selectedSlot?.let { host.model?.band(it) } ?: return
        val items = ReportModel.items(band.band)
        val moving = selection.toList()
        items.removeIf { item -> moving.any { it === item } }
        if (front) items.addAll(moving) else items.addAll(0, moving)
        host.changed(if (front) "Bring to front" else "Send to back")
        repaint()
    }

    private fun nudge(dx: Double, dy: Double) {
        if (selection.isEmpty()) return
        selection.forEach {
            it["x"] = mm(it.num("x") + dx).coerceAtLeast(0.0)
            it["y"] = mm(it.num("y") + dy).coerceAtLeast(0.0)
        }
        host.changed("Move")
        afterSelection()
    }

    private fun popup(e: MouseEvent, layout: BandLayout) {
        val menu = JPopupMenu()
        val x = toMm(e.x - left).coerceAtLeast(0.0)
        val y = toMm(e.y - layout.top).coerceAtLeast(0.0)
        for ((group, tools) in TOOL_GROUPS) {
            val submenu = JMenu("Add $group")
            for ((type, label) in tools)
                submenu.add(JMenuItem(label, ToolIcon(type)).apply { addActionListener { addItem(type, layout.ref.slot, x, y) } })
            menu.add(submenu)
        }
        if (selection.isNotEmpty()) {
            menu.addSeparator()
            menu.add(JMenuItem("Duplicate").apply { addActionListener { duplicateSelected() } })
            menu.add(JMenu("Layout").apply {
                for ((label, kind) in listOf(
                    "Align Lefts" to AlignKind.Lefts, "Align Centers" to AlignKind.Centers, "Align Rights" to AlignKind.Rights,
                    "Align Tops" to AlignKind.Tops, "Align Middles" to AlignKind.Middles, "Align Bottoms" to AlignKind.Bottoms,
                    "Make Same Width" to AlignKind.SameWidth, "Make Same Height" to AlignKind.SameHeight, "Make Same Size" to AlignKind.SameSize,
                    "Center Horizontally" to AlignKind.CenterInBand, "Center Vertically" to AlignKind.CenterVerticallyInBand,
                    "Make Horizontal Spacing Equal" to AlignKind.SpaceAcross, "Make Vertical Spacing Equal" to AlignKind.SpaceDown,
                    "Remove Horizontal Spacing" to AlignKind.RemoveHorizontalSpace, "Remove Vertical Spacing" to AlignKind.RemoveVerticalSpace,
                    "Align to Grid" to AlignKind.AlignToGrid,
                )) add(JMenuItem(label).apply { addActionListener { align(kind) } })
            })
            menu.add(JMenuItem("Bring to Front").apply { addActionListener { order(front = true) } })
            menu.add(JMenuItem("Send to Back").apply { addActionListener { order(front = false) } })
            menu.add(JMenuItem("Delete").apply { addActionListener { deleteSelected() } })
        }
        menu.addSeparator()
        if (selection.isNotEmpty()) {
            menu.add(JMenuItem("Cut").apply { addActionListener { cutSelected() } })
            menu.add(JMenuItem("Copy").apply { addActionListener { copySelected() } })
        }
        menu.add(JMenuItem("Paste").apply { addActionListener { paste(layout.ref.slot) } })
        menu.addSeparator()
        // Insert Band: raporda olmayan bantlar (DevExpress'teki gibi yüzeyden)
        host.model?.let { model ->
            val insert = JMenu("Insert Band")
            val missing = ReportModel.FIXED_BANDS.filter { model.band(it.first) == null } +
                model.groups.indices.flatMap { i ->
                    val group = model.groups[i].mutableObj()
                    val name = group?.text("expression") ?: "?"
                    listOfNotNull(
                        ("groups[$i].header" to "Group Header: $name").takeIf { group?.get("header") == null },
                        ("groups[$i].footer" to "Group Footer: $name").takeIf { group?.get("footer") == null },
                    )
                }
            val details = model.existingDetails.indices.flatMap { i ->
                val report = model.existingDetails[i].mutableObj()?.get("report").mutableObj() ?: return@flatMap emptyList()
                listOf("reportHeader" to "Header", "detail" to "Detail", "reportFooter" to "Footer", "noData" to "No Data")
                    .filter { report[it.first] == null }
                    .map { (key, label) -> "detailReports[$i].$key" to "${model.detailName(i)}: $label" }
            }
            (missing + details).forEach { (slot, label) ->
                insert.add(JMenuItem(label).apply { addActionListener { model.addBand(slot); select(slot, null); host.changed("Insert $label") } })
            }
            insert.isEnabled = missing.isNotEmpty() || details.isNotEmpty()
            menu.add(insert)
            menu.add(JMenuItem("Insert Sub-Band").apply {
                addActionListener { model.addSubBand(layout.ref.slot); host.changed("Insert sub-band") }
            })
            menu.add(JMenuItem("Delete Band").apply {
                addActionListener { model.removeBand(layout.ref.slot); select(null, null); host.changed("Delete ${layout.ref.label}") }
            })
            model.detailOf(layout.ref.slot)?.let { (index, _, _) ->
                menu.add(JMenuItem("Delete ${model.detailName(index)}").apply {
                    addActionListener { model.removeDetailReport(index); select(null, null); host.changed("Delete detail report") }
                })
            }
        }
        menu.add(JMenuItem(if (layout.ref.slot in collapsed) "Expand Band" else "Collapse Band").apply { addActionListener { toggleCollapsed(layout.ref.slot) } })
        menu.add(JMenuItem("Collapse Other Bands").apply { addActionListener { collapseOthers(layout.ref.slot) } })
        if (collapsed.isNotEmpty()) menu.add(JMenuItem("Expand All Bands").apply { addActionListener { expandAll() } })
        menu.show(this, e.x, e.y)
    }

    private fun keys() {
        val menu = if (System.getProperty("os.name").lowercase().contains("mac")) InputEvent.META_DOWN_MASK else InputEvent.CTRL_DOWN_MASK
        fun bind(stroke: KeyStroke, name: String, action: () -> Unit) {
            getInputMap(JComponent.WHEN_FOCUSED).put(stroke, name)
            actionMap.put(name, object : AbstractAction() {
                override fun actionPerformed(e: ActionEvent) = action()
            })
        }
        bind(KeyStroke.getKeyStroke(KeyEvent.VK_DELETE, 0), "delete") { deleteSelected() }
        bind(KeyStroke.getKeyStroke(KeyEvent.VK_BACK_SPACE, 0), "backspace") { deleteSelected() }
        bind(KeyStroke.getKeyStroke(KeyEvent.VK_D, menu), "duplicate") { duplicateSelected() }
        bind(KeyStroke.getKeyStroke(KeyEvent.VK_A, menu), "selectAll") { selectAll() }
        bind(KeyStroke.getKeyStroke(KeyEvent.VK_C, menu), "copy") { copySelected() }
        bind(KeyStroke.getKeyStroke(KeyEvent.VK_X, menu), "cut") { cutSelected() }
        bind(KeyStroke.getKeyStroke(KeyEvent.VK_V, menu), "paste") { paste() }
        bind(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "deselect") { select(selectedSlot, null) }
        for ((key, delta) in listOf(KeyEvent.VK_LEFT to (-1.0 to 0.0), KeyEvent.VK_RIGHT to (1.0 to 0.0), KeyEvent.VK_UP to (0.0 to -1.0), KeyEvent.VK_DOWN to (0.0 to 1.0))) {
            bind(KeyStroke.getKeyStroke(key, 0), "move$key") { nudge(delta.first, delta.second) }
            bind(KeyStroke.getKeyStroke(key, InputEvent.SHIFT_DOWN_MASK), "moveFast$key") { nudge(delta.first * 5, delta.second * 5) }
            bind(KeyStroke.getKeyStroke(key, InputEvent.ALT_DOWN_MASK), "moveFine$key") { nudge(delta.first / 10, delta.second / 10) }
        }
    }

    /** Alan listesinden (`field:ad`, `param:ad`) ya da araç kutusundan (`tool:text`) bırakılan öğe. */
    private fun isHeader(slot: String) = slot in setOf("pageHeader", "reportHeader") || slot.endsWith(".header")

    private inner class DropHandler : TransferHandler() {
        override fun canImport(support: TransferHandler.TransferSupport): Boolean = support.isDataFlavorSupported(DataFlavor.stringFlavor)

        override fun importData(support: TransferHandler.TransferSupport): Boolean {
            if (!support.isDrop) return false
            val data = runCatching { support.transferable.getTransferData(DataFlavor.stringFlavor) as String }.getOrNull() ?: return false
            val point = support.dropLocation.dropPoint
            val layout = layoutAt(point) ?: return false
            val x = Math.round(toMm(point.x - left)).toDouble().coerceAtLeast(0.0)
            val y = Math.round(toMm(point.y - layout.top)).toDouble().coerceAtLeast(0.0)
            when {
                data.startsWith("field:") -> {
                    // Başlık bandında başlık metni (DevExpress'te sağ tuşla sürükleme), diğerlerinde bağlı alan
                    val name = data.removePrefix("field:").substringBefore('|')
                    val caption = data.substringAfter('|', name)
                    if (isHeader(layout.ref.slot)) {
                        addItem("text", layout.ref.slot, x, y, caption)
                        selectedItem?.let { it["bold"] = true; host.changed("Caption") }
                    } else {
                        addItem("text", layout.ref.slot, x, y, "{[$name]}")
                    }
                }
                data.startsWith("param:") -> addItem("text", layout.ref.slot, x, y, "{?" + data.removePrefix("param:") + "}")
                data.startsWith("tool:") -> addItem(data.removePrefix("tool:"), layout.ref.slot, x, y)
                data.startsWith("fields:") -> {
                    // Birden çok alan: başlık bandında sütun başlıkları, diğer bantlarda bağlı değerler (tablo olarak)
                    val entries = data.removePrefix("fields:").split(';').filter { it.isNotBlank() }
                        .map { it.substringBefore('|') to it.substringAfter('|', it.substringBefore('|')) }
                    val header = isHeader(layout.ref.slot)
                    addTable(layout.ref.slot, x, y, entries.map { (name, caption) -> if (header) caption else "{[$name]}" }, bold = header)
                }
                else -> return false
            }
            return true
        }
    }

    companion object {
        private const val CLIPBOARD_PREFIX = "canfx-report-items:"
        /** Araç kutusu grupları (DevExpress'teki gibi): grup → (tür, görünen ad). */
        val TOOL_GROUPS: List<Pair<String, List<Pair<String, String>>>> = listOf(
            "Basic Controls" to listOf(
                "text" to "Label", "checkbox" to "Check Box", "image" to "Picture Box", "panel" to "Panel", "table" to "Table",
                "pageinfo" to "Page Info", "pagebreak" to "Page Break", "comb" to "Character Comb", "richtext" to "Rich Text",
            ),
            "Graphics" to listOf("line" to "Line", "rectangle" to "Rectangle", "shape" to "Shape"),
            "Data Visualization" to listOf(
                "chart" to "Chart", "sparkline" to "Sparkline", "gauge" to "Gauge", "barcode" to "Barcode", "matrix" to "Pivot Grid (Matrix)",
            ),
            "Report Composition" to listOf("subreport" to "Sub-Report", "toc" to "Table of Contents", "pdf" to "PDF Content"),
        )

        /** Tasarımcı yuvası → çapraz bant öğesinin bant adı (`groups[0].header` → `Groups[0].Header`). */
        fun crossBandName(slot: String): String = slot.split('.').joinToString(".") { part -> part.replaceFirstChar { it.uppercase() } }

        /** Araç kutusu: tür → görünen ad (gruplar düzleştirilmiş). */
        val TOOLS: List<Pair<String, String>> = TOOL_GROUPS.flatMap { it.second }

        /** `{[alan]}` tek başına alan ifadesi. */
        private val BOUND_FIELD = Regex("""\{\[[^\]]+]}""")

        /** Ekranda bağlı alan DevExpress'teki gibi `[alan]`, parametre `[?ad]`; diğer ifadeler süslü parantezle kalır. */
        fun display(text: String): String =
            text.replace(BOUND_FIELD) { it.value.substring(1, it.value.length - 1) }
                .replace(Regex("""\{\?([A-Za-z_][A-Za-z0-9_]*)}""")) { "[?${it.groupValues[1]}]" }
    }
}
