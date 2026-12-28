package com.lessplain.ide.inlay

import com.intellij.icons.AllIcons
import com.intellij.openapi.editor.EditorCustomElementRenderer
import com.intellij.openapi.editor.Inlay
import com.intellij.openapi.editor.InlayModel
import com.intellij.openapi.editor.event.VisibleAreaListener
import com.intellij.openapi.editor.ex.EditorEx
import com.intellij.openapi.util.Disposer
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import com.lessplain.ide.uiRead
import com.lessplain.model.NodeDetail
import com.lessplain.ui.components.UnderstandingControlPainter
import com.lessplain.ui.components.UnderstandingUiStyle
import com.lessplain.ui.components.compactIconButton
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import javax.swing.JPanel
import javax.swing.JTextPane
import javax.swing.text.SimpleAttributeSet
import javax.swing.text.StyleConstants

/** 回调只在本次阅读期间有效，不写进图快照。 */
internal data class DetailControls(
    val topic: Int,
    val topics: Int,
    val move: (Int) -> Unit,
    val switch: (Int) -> Unit,
    val exit: () -> Unit,
)

internal data class DetailReading(
    val detail: NodeDetail,
    val controls: DetailControls?,
    val ask: ((EditorEx, java.awt.Rectangle) -> Unit)?,
)

/** 原生块内嵌组件占据独立行高；锚点始终位于整个高亮范围之后，滚出视口时不吸附。 */
internal class DetailBubble(
    private val target: EditorEx,
    range: IntRange,
    reading: DetailReading,
) : AutoCloseable {
    private val detail = reading.detail
    private var closed = false
    private val excerptLength = range.last - range.first
    private var measured = Dimension(1, 1)
    private var measuredViewportWidth = -1
    private val lifetime = Disposer.newDisposable("Lessplain source bubble")
    private val back = reading.controls?.let { controls ->
        compactIconButton(AllIcons.Actions.Back, "返回节点") { if (!closed) controls.exit() }
    }
    private val preview = JTextPane().apply {
        isEditable = false
        font = UIUtil.getLabelFont()
        margin = JBUI.insets(6, 10)
        caret = object : javax.swing.text.DefaultCaret() {
            override fun paint(graphics: java.awt.Graphics) = Unit
            override fun adjustVisibility(location: java.awt.Rectangle) = Unit
        }
        styledDocument.insertString(0, detail.title, null)
        val body = detail.context.body.removePrefix(detail.title + "\n").trim()
        if (body != detail.title) {
            val regular = SimpleAttributeSet().apply { StyleConstants.setBold(this, false) }
            styledDocument.insertString(document.length, "\n$body", regular)
        }
        val heading = SimpleAttributeSet().apply {
            StyleConstants.setBold(this, true)
            StyleConstants.setForeground(this, UnderstandingUiStyle.detailTitleForeground)
        }
        styledDocument.setCharacterAttributes(0, detail.title.length, heading, false)
        val titleLayout = SimpleAttributeSet().apply {
            StyleConstants.setAlignment(this, StyleConstants.ALIGN_CENTER)
            // 左侧返回按钮占了一列，标题段在右侧留出同样的宽度。
            StyleConstants.setRightIndent(this, (back?.preferredSize?.width ?: 0).toFloat())
        }
        styledDocument.setParagraphAttributes(0, detail.title.length, titleLayout, false)
        caretPosition = 0
    }
    private val card = object : JPanel(BorderLayout()) {
        override fun paint(graphics: java.awt.Graphics) {
            if (!target.isPurePaintingMode) super.paint(graphics)
        }
        override fun getPreferredSize(): Dimension = Dimension(measured)
        override fun paintComponent(graphics: java.awt.Graphics) {
            val g = graphics.create() as java.awt.Graphics2D
            try {
                g.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON)
                g.color = background
                val arc = JBUI.scale(12)
                g.fillRoundRect(0, 0, width, height, arc, arc)
                g.color = javax.swing.UIManager.getColor("Component.borderColor") ?: UIUtil.getLabelDisabledForeground()
                g.drawRoundRect(0, 0, width - 1, height - 1, arc, arc)
            } finally { g.dispose() }
        }
    }
    private val footer = JPanel(BorderLayout()).apply {
        isOpaque = false
        val caption = javax.swing.JLabel("${detail.index + 1} / ${detail.count}")
        caption.foreground = UIUtil.getContextHelpForeground()
        caption.border = JBUI.Borders.empty(0, 8)
        add(caption, BorderLayout.CENTER)
        val actions = JPanel(java.awt.FlowLayout(java.awt.FlowLayout.RIGHT, 0, 0)).apply { isOpaque = false }
        add(actions, BorderLayout.EAST)
        reading.ask?.let { ask ->
            val button = object : javax.swing.JButton("提问", com.lessplain.ui.questions.QuestionBubbleIcon) {
                override fun paintComponent(graphics: java.awt.Graphics) {
                    val g = graphics.create() as java.awt.Graphics2D
                    try {
                        val pressed = model.isArmed && model.isPressed
                        UnderstandingControlPainter.paintBackground(
                            g, java.awt.Rectangle(width, height), enabled = isEnabled,
                            hovered = model.isRollover, pressed = pressed, focused = isFocusOwner, quiet = true,
                        )
                        if (pressed) g.translate(0, JBUI.scale(1))
                        super.paintComponent(g)
                    } finally { g.dispose() }
                }
            }.apply {
                isRolloverEnabled = true
                cursor = java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR)
                isOpaque = false
                isContentAreaFilled = false
                border = JBUI.Borders.empty(2, 6)
                addActionListener {
                    if (!closed) ask(target, javax.swing.SwingUtilities.convertRectangle(parent, bounds, target.contentComponent))
                }
            }
            actions.add(button)
        }
        reading.controls?.let { controls ->
            val before = JPanel(java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 0, 0)).apply { isOpaque = false }
            add(before, BorderLayout.WEST)
            if (controls.topics > 1) {
                before.add(compactIconButton(TopicArrow(false), "上一主题") { if (!closed) controls.switch(-1) }.apply {
                    isEnabled = controls.topic > 0
                })
            }
            before.add(compactIconButton(AllIcons.Actions.Back, "上一条讲解") { if (!closed) controls.move(-1) }.apply {
                isEnabled = detail.index > 0
            })
            actions.add(compactIconButton(AllIcons.Actions.Forward, "下一条讲解") { if (!closed) controls.move(1) }.apply {
                isEnabled = detail.index + 1 < detail.count
            })
            if (controls.topics > 1) {
                actions.add(compactIconButton(TopicArrow(true), "下一主题") { if (!closed) controls.switch(1) }.apply {
                    isEnabled = controls.topic + 1 < controls.topics
                })
            }
        }
    }
    private val resize = object : ComponentAdapter() {
        override fun componentResized(event: ComponentEvent) { if (!closed) uiRead { refresh() } }
    }
    private val scroll = VisibleAreaListener {
        if (!closed) uiRead {
            if (measuredViewportWidth != target.scrollingModel.visibleArea.width) refresh() else position()
        }
    }
    private var inlay: Inlay<*>? = null
    val installed get() = inlay?.isValid == true

    /** 首次定位时可见区可能刚从零宽变为实际宽度，按最终换行高度计算。 */
    fun navigationBounds(): java.awt.Rectangle? {
        if (closed) return null
        if (measuredViewportWidth != target.scrollingModel.visibleArea.width) refresh() else position()
        return inlay?.bounds
    }

    init {
        card.isOpaque = false
        card.border = JBUI.Borders.empty(8)
        back?.let { button ->
            card.add(JPanel(BorderLayout()).apply {
                isOpaque = false
                add(button, BorderLayout.NORTH)
            }, BorderLayout.WEST)
        }
        card.add(preview, BorderLayout.CENTER)
        card.add(footer, BorderLayout.SOUTH)
        preview.componentPopupMenu = javax.swing.JPopupMenu().apply {
            add("复制").addActionListener { preview.copy() }
        }
        refresh()
        val offset = range.last
        try {
            inlay = target.inlayModel.addBlockElement(offset, true, false, 0, object : EditorCustomElementRenderer {
                override fun calcWidthInPixels(inlay: Inlay<*>) = 1
                override fun calcHeightInPixels(inlay: Inlay<*>) = card.preferredSize.height
                override fun paint(inlay: Inlay<*>, g: java.awt.Graphics, region: java.awt.Rectangle, attributes: com.intellij.openapi.editor.markup.TextAttributes) { position() }
            })
                ?: error("当前编辑器无法展示内嵌讲解")
            Disposer.register(requireNotNull(inlay)) { release() }
            target.contentComponent.add(card)
            target.inlayModel.addListener(object : InlayModel.SimpleAdapter() {
                override fun onUpdated(changed: Inlay<*>, flags: Int) {
                    if (!target.inlayModel.isInBatchMode) position()
                }
                override fun onBatchModeFinish(editor: com.intellij.openapi.editor.Editor) { position() }
            }, lifetime)
            target.scrollingModel.addVisibleAreaListener(scroll)
            target.foldingModel.addListener(object : com.intellij.openapi.editor.ex.FoldingListener {
                override fun onFoldProcessingEnd() { position() }
            }, lifetime)
            target.addPropertyChangeListener(java.beans.PropertyChangeListener { if (!closed) uiRead { refresh() } }, lifetime)
            target.scrollPane.viewport.addComponentListener(resize)
            position()
        } catch (failure: Throwable) { close(); throw failure }
    }

    private fun refresh() {
        if (closed || target.isPurePaintingMode) return
        preview.isOpaque = false
        card.background = javax.swing.UIManager.getColor("ToolTip.background") ?: UIUtil.getPanelBackground()
        if (card.background == target.colorsScheme.defaultBackground) {
            val base = card.background
            val foreground = target.colorsScheme.defaultForeground
            card.background = java.awt.Color((base.red * 9 + foreground.red) / 10, (base.green * 9 + foreground.green) / 10, (base.blue * 9 + foreground.blue) / 10)
        }
        measure()
        card.revalidate()
        inlay?.update()
        position()
    }

    /** 直接排版文本 View，不临时压缩实际组件，避免选区滚动和旧尺寸缓存干扰。 */
    private fun measure() {
        measuredViewportWidth = target.scrollingModel.visibleArea.width
        val width = minOf(JBUI.scale(640), measuredViewportWidth.takeIf { it > 0 }?.let { (it - JBUI.scale(24)).coerceAtLeast(1) } ?: JBUI.scale(640))
        val textInsets = preview.insets
        val root = preview.ui.getRootView(preview)
        val available = width - card.insets.left - card.insets.right - (back?.preferredSize?.width ?: 0)
        root.setSize((available - textInsets.left - textInsets.right).coerceAtLeast(1).toFloat(), Float.MAX_VALUE)
        val height = kotlin.math.ceil(root.getPreferredSpan(javax.swing.text.View.Y_AXIS).toDouble()).toInt()
        val bodyHeight = maxOf(height + textInsets.top + textInsets.bottom, back?.preferredSize?.height ?: 0)
        measured = Dimension(width, bodyHeight +
            card.insets.top + card.insets.bottom + footer.preferredSize.height)
    }

    /** 水平围绕高亮片段居中并夹在可见区域内，垂直坐标始终由原生块布局决定。 */
    private fun position() {
        if (closed || target.isPurePaintingMode || target.inlayModel.isInBatchMode) return
        val bounds = inlay?.bounds
        card.isVisible = bounds != null
        if (bounds == null) return
        val area = target.scrollingModel.visibleArea
        val offset = inlay?.offset ?: return
        val start = target.offsetToXY((offset - excerptLength).coerceAtLeast(0))
        val end = target.offsetToXY(offset)
        val center = if (start.y == end.y) (start.x + end.x) / 2 else end.x / 2
        val size = card.preferredSize
        val left = bubbleLeft(center, area.x, area.width, size.width, JBUI.scale(12))
        val next = java.awt.Rectangle(left, bounds.y, size.width, bounds.height)
        if (card.bounds != next) {
            card.bounds = next
            card.repaint()
        }
        card.doLayout()
        back?.parent?.doLayout()
        footer.doLayout()
        footer.components.forEach { it.doLayout() }
    }

    private fun release() {
        if (closed) return
        closed = true
        Disposer.dispose(lifetime)
        target.scrollPane.viewport.removeComponentListener(resize)
        target.scrollingModel.removeVisibleAreaListener(scroll)
        target.contentComponent.remove(card)
        target.contentComponent.repaint()
    }

    override fun close() {
        if (closed) return
        inlay?.takeIf { it.isValid }?.let(Disposer::dispose)
        release()
    }
}

/** 居中优先，左右边界保留阅读间距；窄视口也不生成负宽度。 */
internal fun bubbleLeft(center: Int, viewportX: Int, viewportWidth: Int, width: Int, gap: Int): Int {
    val left = viewportX + minOf(gap, (viewportWidth - width).coerceAtLeast(0) / 2)
    val right = (viewportX + viewportWidth - gap - width).coerceAtLeast(left)
    return (center - width / 2).coerceIn(left, right)
}
