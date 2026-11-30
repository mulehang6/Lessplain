package com.lessplain.tutorial.reading

import com.lessplain.tutorial.markdown.TutorialStep

import com.intellij.openapi.editor.EditorCustomElementRenderer
import com.intellij.openapi.editor.Inlay
import com.intellij.openapi.editor.InlayModel
import com.intellij.openapi.editor.event.VisibleAreaListener
import com.intellij.openapi.editor.ex.EditorEx
import com.intellij.openapi.util.Disposer
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import com.lessplain.ide.uiRead
import com.lessplain.tutorial.TutorialAnnotation
import com.lessplain.tutorial.TutorialProblem
import com.lessplain.tutorial.annotation.TutorialAnswerSelection
import com.lessplain.tutorial.editor.TutorialFileJumpIcon
import com.lessplain.tutorial.editor.TutorialPreviewPane
import com.lessplain.ui.components.NativeMenuItem
import com.lessplain.ui.components.installNativeMenu
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.JPanel

/** 原生块内嵌组件占据独立行高；锚点始终位于整个高亮范围之后，滚出视口时不吸附。 */
internal class TutorialSourceBubble(
    private val view: TutorialStepHost,
    private val target: EditorEx,
    point: TutorialStep,
    range: IntRange,
    private val question: (String?, IntRange?) -> TutorialAnnotation,
    private val above: Boolean = false,
) : AutoCloseable {
    private val service = view.service
    private var point = point
    private var closed = false
    private val sourceRange = range
    fun covers(document: com.intellij.openapi.editor.Document?, start: Int, end: Int): Boolean =
        !closed && document === target.document && start <= sourceRange.last && end > sourceRange.first
    private var measured = Dimension(1, 1)
    private var measuredViewportWidth = -1
    private val lifetime = Disposer.newDisposable("Lessplain source bubble")
    internal val preview = TutorialPreviewPane(view.document, service, view.id, target, inlineResources = false).apply {
        hideHeadings = true
        margin = JBUI.insets(10, 12)
        caret = object : javax.swing.text.DefaultCaret() {
            override fun paint(graphics: java.awt.Graphics) = Unit
            override fun adjustVisibility(location: java.awt.Rectangle) = Unit
        }
    }
    internal val card = object : JPanel(BorderLayout()) {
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
    internal val previous = com.lessplain.ui.components.compactIconButton(com.intellij.icons.AllIcons.Actions.Back, "上一步") { view.steps.move(-1) }
    internal val next = com.lessplain.ui.components.compactIconButton(com.intellij.icons.AllIcons.Actions.Forward, "下一步") { view.steps.move(1) }
    private val edit = com.lessplain.ui.components.compactIconButton(com.intellij.icons.AllIcons.Actions.Edit, "编辑讲解") { form.edit(this.point) }
    private val navigation = JPanel(BorderLayout()).apply {
        isOpaque = false; add(previous, BorderLayout.WEST); add(next, BorderLayout.EAST)
        add(JPanel(java.awt.FlowLayout(java.awt.FlowLayout.RIGHT, 0, 0)).apply { isOpaque = false; add(edit) }, BorderLayout.CENTER)
    }
    internal val form = TutorialBubbleForm(view) { updateContent() }
    private val stale = javax.swing.JButton("源码已变化，复制更新上下文").apply {
        isVisible = false
        addActionListener { view.steps.copyStaleSource() }
    }
    private val footer = JPanel(BorderLayout()).apply {
        isOpaque = false
        add(navigation, BorderLayout.SOUTH)
        add(stale, BorderLayout.NORTH)
    }

    fun showStaleSource() {
        stale.isVisible = true
        measure()
        inlay?.update()
        card.revalidate()
    }
    private val selection = TutorialAnswerSelection(preview, enabled = { !service.store.readOnly && !form.panel.isVisible }, installMenu = false) { selected -> ask(selected) }
    internal val hover = TutorialBubbleHover(target, card)
    private val resize = object : ComponentAdapter() {
        override fun componentResized(event: ComponentEvent) { if (!closed) uiRead { refresh() } }
    }
    private val scroll = VisibleAreaListener {
        if (!closed) uiRead {
            if (measuredViewportWidth != target.scrollingModel.visibleArea.width) refresh() else position()
        }
    }
    internal var inlay: Inlay<*>? = null
        private set

    init {
        card.isOpaque = false
        card.border = JBUI.Borders.empty(8)
        card.add(preview, BorderLayout.CENTER)
        card.add(footer, BorderLayout.SOUTH)
        installNativeMenu(preview) {
            listOf(
                NativeMenuItem("复制", !preview.selectedText.isNullOrEmpty()) { preview.copy() },
                NativeMenuItem("追问此处", !service.store.readOnly) { ask(preview.selectedText) },
            )
        }
        preview.addMouseListener(object : MouseAdapter() {
            override fun mouseReleased(event: MouseEvent) {
                if (javax.swing.SwingUtilities.isLeftMouseButton(event)) preview.openLink(event.point)
            }
        })
        refresh()
        val offset = if (above) range.first else bubbleOffset(range, target.document.textLength)
        try {
            inlay = target.inlayModel.addBlockElement(offset, true, above, 0, object : EditorCustomElementRenderer {
                override fun calcWidthInPixels(inlay: Inlay<*>) = 1
                override fun calcHeightInPixels(inlay: Inlay<*>) = card.preferredSize.height
                override fun paint(inlay: Inlay<*>, g: java.awt.Graphics, region: java.awt.Rectangle, attributes: com.intellij.openapi.editor.markup.TextAttributes) { position() }
            })
                ?: throw TutorialProblem("BUBBLE_UNAVAILABLE", "source", "当前编辑器无法展示内嵌讲解")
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
            val navigationChanges = service.onChanged { if (!closed) updateNavigation() }
            Disposer.register(lifetime) { navigationChanges.close() }
            target.scrollPane.viewport.addComponentListener(resize)
            service.sourceBubble?.close()
            service.sourceBubble = this
            refreshGraphMarker()
            position()
        } catch (failure: Throwable) { release(); throw failure }
    }

    fun refresh(point: TutorialStep = this.point) {
        if (closed || target.isPurePaintingMode) return
        this.point = point
        preview.sourceRange = point.range.takeIf { point.answerId == null }
        preview.supplementalMarkdown = point.answerId?.let { service.store.annotation(it).answer }
        preview.refresh()
        preview.isOpaque = false
        card.background = javax.swing.UIManager.getColor("ToolTip.background") ?: UIUtil.getPanelBackground()
        if (card.background == target.colorsScheme.defaultBackground) {
            val base = card.background
            val foreground = target.colorsScheme.defaultForeground
            card.background = java.awt.Color((base.red * 9 + foreground.red) / 10, (base.green * 9 + foreground.green) / 10, (base.blue * 9 + foreground.blue) / 10)
        }
        updateNavigation()
        edit.isVisible = !service.store.readOnly
        measure()
        card.revalidate()
        inlay?.update()
        position()
    }

    /** 直接排版文本 View，不临时压缩实际组件，避免选区滚动和旧尺寸缓存干扰。 */
    private fun measure() {
        measuredViewportWidth = target.scrollingModel.visibleArea.width
        val width = minOf(JBUI.scale(640), (measuredViewportWidth - JBUI.scale(24)).coerceAtLeast(1))
        val textInsets = preview.insets
        val root = preview.ui.getRootView(preview)
        root.setSize((width - card.insets.left - card.insets.right - textInsets.left - textInsets.right).coerceAtLeast(1).toFloat(), Float.MAX_VALUE)
        val height = if (form.editing) form.panel.preferredSize.height
            else kotlin.math.ceil(root.getPreferredSpan(javax.swing.text.View.Y_AXIS).toDouble()).toInt() + textInsets.top + textInsets.bottom
        val questionHeight = if (form.panel.isVisible && !form.editing) form.panel.preferredSize.height else 0
        measured = Dimension(width, height + questionHeight + card.insets.top + card.insets.bottom + navigation.preferredSize.height)
    }

    /** 水平围绕高亮片段居中并夹在可见区域内，垂直坐标始终由原生块布局决定。 */
    private fun position() {
        if (closed || target.isPurePaintingMode || target.inlayModel.isInBatchMode) return
        val bounds = inlay?.bounds
        card.isVisible = bounds != null
        if (bounds == null) return
        val area = target.scrollingModel.visibleArea
        val start = target.offsetToXY(sourceRange.first.coerceIn(0, target.document.textLength))
        val end = target.offsetToXY(sourceRange.last.coerceIn(0, target.document.textLength))
        val center = if (start.y == end.y) (start.x + end.x) / 2 else end.x / 2
        val size = card.preferredSize
        val left = bubbleLeft(center, area.x, area.width, size.width, JBUI.scale(12))
        val next = java.awt.Rectangle(left, bounds.y, size.width, bounds.height)
        if (card.bounds != next) {
            card.bounds = next
            card.doLayout()
            card.repaint()
        }
        card.doLayout()
        footer.doLayout()
        form.panel.doLayout()
    }

    private fun updateContent() {
        selection.dismiss()
        card.remove(preview); card.remove(form.panel); footer.remove(form.panel)
        card.add(if (form.editing) form.panel else preview, BorderLayout.CENTER)
        if (form.panel.isVisible && !form.editing) footer.add(form.panel, BorderLayout.CENTER)
        updateNavigation()
        measure(); card.revalidate(); inlay?.update(); position()
    }

    private fun updateNavigation() {
        fun update(button: com.intellij.openapi.actionSystem.impl.ActionButton, delta: Int, stepIcon: javax.swing.Icon,
                   stepLabel: String, fileIcon: TutorialFileJumpIcon, fileLabel: String) {
            val withinFile = view.steps.canMove(delta)
            val label = if (withinFile) stepLabel else fileLabel
            button.presentation.icon = if (withinFile) stepIcon else fileIcon
            button.presentation.text = label
            button.accessibleContext.accessibleName = label
            button.isEnabled = !form.editing && (withinFile || view.steps.adjacentFile(delta) != null)
        }
        update(previous, -1, com.intellij.icons.AllIcons.Actions.Back, "上一步", TutorialFileJumpIcon.PREVIOUS, "上一篇教程")
        update(next, 1, com.intellij.icons.AllIcons.Actions.Forward, "下一步", TutorialFileJumpIcon.NEXT, "下一篇教程")
    }

    private fun ask(selected: String?) {
        service.attempt { form.ask(question(selected, preview.selectedSource().takeIf { point.answerId == null })) }
    }

    private fun refreshGraphMarker() {
        if (!service.project.isDisposed) service.project.getServiceIfCreated(com.lessplain.ide.UnderstandingService::class.java)?.refreshSourceMarkers()
    }

    private fun release() {
        if (closed) return
        closed = true
        Disposer.dispose(lifetime)
        target.scrollPane.viewport.removeComponentListener(resize)
        target.scrollingModel.removeVisibleAreaListener(scroll)
        target.contentComponent.remove(card)
        target.contentComponent.repaint()
        hover.close(); form.close(); selection.close(); preview.close()
        if (service.sourceBubble === this) {
            service.sourceBubble = null
            refreshGraphMarker()
        }
    }

    override fun close() {
        if (closed) return
        inlay?.takeIf { it.isValid }?.let(Disposer::dispose)
        release()
    }
}

/** 用末字符锚定下方块，避免范围末端正好在下一行或软换行边界时插进选区。 */
internal fun bubbleOffset(range: IntRange, length: Int): Int = range.last.coerceIn(0, length)

/** 居中优先，左右边界保留阅读间距；窄视口也不生成负宽度。 */
internal fun bubbleLeft(center: Int, viewportX: Int, viewportWidth: Int, width: Int, gap: Int): Int {
    val left = viewportX + minOf(gap, (viewportWidth - width).coerceAtLeast(0) / 2)
    val right = (viewportX + viewportWidth - gap - width).coerceAtLeast(left)
    return (center - width / 2).coerceIn(left, right)
}
