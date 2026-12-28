package com.lessplain.diagram.controls.popup

import com.intellij.openapi.Disposable
import com.intellij.openapi.ui.popup.JBPopup
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.ui.popup.JBPopupListener
import com.intellij.openapi.ui.popup.LightweightWindowEvent
import com.intellij.openapi.util.text.HtmlChunk
import com.intellij.util.ui.JBUI
import com.lessplain.diagram.controls.DiagramHierarchyItem
import com.lessplain.diagram.render.GraphControlIcon
import com.lessplain.diagram.render.GraphControlIconKind
import com.lessplain.ui.components.CanvasUiFonts
import com.lessplain.ui.components.UnderstandingUiMetrics
import com.lessplain.ui.components.UnderstandingUiStyle
import com.lessplain.ui.components.popup.popupMask
import com.lessplain.ui.components.popup.repackWithinScreen
import java.awt.BorderLayout
import java.awt.Component
import java.awt.Dimension
import java.awt.EventQueue
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.event.ActionEvent
import java.awt.event.HierarchyEvent
import java.awt.event.HierarchyListener
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.event.MouseMotionAdapter
import javax.swing.AbstractAction
import javax.swing.BorderFactory
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.KeyStroke
import javax.swing.ListCellRenderer
import javax.swing.ListSelectionModel
import javax.swing.ScrollPaneConstants
import javax.swing.SwingUtilities

internal enum class NavigationMenu(val title: String) {
    HIERARCHY("理解层级"), CLUSTERS("跳转到分组"), PERSPECTIVES("视角"),
}

/** 层级、分组与视角入口使用原生弹层与共用主题，只有打开时才创建列表和字体监听器。 */
internal class DiagramHierarchyPopup(
    private val anchor: JComponent,
    private val items: () -> List<DiagramHierarchyItem>,
    private val menu: NavigationMenu = NavigationMenu.HIERARCHY,
    private val navigate: (Int) -> Unit,
) : Disposable {
    private var popup: JBPopup? = null
    private var panel: DiagramHierarchyPanel? = null
    private var disposed = false
    private var closing = false
    private val visibility = HierarchyListener { event ->
        if (event.changeFlags and HierarchyEvent.SHOWING_CHANGED.toLong() != 0L && !anchor.isShowing) close()
    }

    init { anchor.addHierarchyListener(visibility) }

    fun toggle() {
        if (disposed) return
        if (popup?.isDisposed == false) { close(); return }
        val content = createPanel() ?: return
        panel = content
        try {
            val created = JBPopupFactory.getInstance().createComponentPopupBuilder(content, content.list)
                .apply {
                    if (menu != NavigationMenu.HIERARCHY) setMaskProvider(popupMask).setShowShadow(true)
                    else setTitle(menu.title)
                }
                .setFocusable(true)
                .setRequestFocus(true)
                .setCancelOnClickOutside(true)
                .setCancelKeyEnabled(true)
                .setCancelOnWindowDeactivation(true)
                .setCancelOnOtherWindowOpen(true)
                .setLocateWithinScreenBounds(true)
                .setCancelCallback { mayCancel() }
                .createPopup()
            popup = created
            created.addListener(object : JBPopupListener {
                override fun onClosed(event: LightweightWindowEvent) {
                    if (popup === created) { popup = null; panel = null }
                    content.close()
                    created.removeListener(this)
                }
            })
            created.showUnderneathOf(anchor)
            resizeToContent()
            content.list.ensureIndexIsVisible(content.list.selectedIndex)
        } catch (failure: RuntimeException) {
            close()
            content.close()
            throw failure
        }
    }

    /** 每次展开都读取当前选择，行索引只在这一份快照内使用。 */
    fun createPanel(): DiagramHierarchyPanel? {
        val snapshot = items().toList()
        if (snapshot.isEmpty()) return null
        return DiagramHierarchyPanel(snapshot, ::resizeToContent, menu) { index ->
            close()
            snapshot.getOrNull(index)?.let { navigate(it.targetIndex) }
        }
    }

    private fun resizeToContent() = popup.repackWithinScreen()

    private fun mayCancel(): Boolean {
        if (closing) return true
        val source = (EventQueue.getCurrentEvent() as? MouseEvent)?.source as? Component ?: return true
        return source !== anchor && !SwingUtilities.isDescendingFrom(source, anchor)
    }

    fun close() {
        val current = popup
        val content = panel
        closing = true
        try {
            if (current?.isDisposed == false) current.cancel()
            if (current?.isDisposed == false) current.dispose()
        } finally {
            content?.close()
            popup = null
            panel = null
            closing = false
        }
    }

    override fun dispose() {
        if (disposed) return
        disposed = true
        close()
        anchor.removeHierarchyListener(visibility)
    }
}

/** 标题和状态分列；缩进用尺寸表达，不用空格或树形字符拼接文本。 */
internal class DiagramHierarchyPanel(
    private val entries: List<DiagramHierarchyItem>,
    private val onMetricsChanged: () -> Unit = {},
    private val menu: NavigationMenu = NavigationMenu.HIERARCHY,
    private val choose: (Int) -> Unit,
) : JPanel(BorderLayout()), AutoCloseable {
    private val compact = menu != NavigationMenu.HIERARCHY
    val list = object : JList<DiagramHierarchyItem>(entries.toTypedArray()) {
        override fun getToolTipText(event: MouseEvent): String? {
            val index = locationToIndex(event.point)
            return entries.getOrNull(index)?.takeIf { getCellBounds(index, index)?.contains(event.point) == true }
                ?.let { "<html>${HtmlChunk.text(it.title)}</html>" }
        }
    }.apply {
        isOpaque = false
        selectionMode = ListSelectionModel.SINGLE_SELECTION
        border = BorderFactory.createEmptyBorder()
        if (compact) selectionBackground = java.awt.Color(0, 0, 0, 0)
        cellRenderer = if (compact) CanvasMenuRowRenderer(menu) else HierarchyRowRenderer()
        selectedIndex = entries.indexOfFirst { it.current }.takeIf { it >= 0 } ?: entries.indices.firstOrNull() ?: -1
        if (menu != NavigationMenu.PERSPECTIVES) toolTipText = ""
        accessibleContext.accessibleName = menu.title
    }
    // 短菜单直接显示列表，避免主题的视口内边距让最后一行触发滚动条。
    private val content: JComponent = if (entries.size <= UnderstandingUiMetrics.POPUP_VISIBLE_ROWS) list else JScrollPane(
        list, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
        ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER).apply {
        border = BorderFactory.createEmptyBorder()
        isOpaque = false
        viewport.isOpaque = false
    }
    private val fonts = CanvasUiFonts(listOf(list)) { measure(); onMetricsChanged() }

    init {
        background = UnderstandingUiStyle.surface
        border = JBUI.Borders.empty(if (compact) 4 else UnderstandingUiMetrics.GAP)
        add(content, BorderLayout.CENTER)
        list.addMouseMotionListener(object : MouseMotionAdapter() {
            override fun mouseMoved(event: MouseEvent) {
                val index = list.locationToIndex(event.point)
                if (list.getCellBounds(index, index)?.contains(event.point) == true) list.selectedIndex = index
            }
        })
        list.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(event: MouseEvent) {
                if (!SwingUtilities.isLeftMouseButton(event)) return
                val index = list.locationToIndex(event.point)
                if (list.getCellBounds(index, index)?.contains(event.point) == true) choose(index)
            }
        })
        list.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke("ENTER"), "choose-level")
        list.actionMap.put("choose-level", object : AbstractAction() {
            override fun actionPerformed(event: ActionEvent) {
                list.selectedIndex.takeIf { it in entries.indices }?.let(choose)
            }
        })
        measure()
    }

    private fun measure() {
        val metrics = list.getFontMetrics(list.font)
        val width = if (compact) {
            list.fixedCellHeight = maxOf(JBUI.scale(24), metrics.height + JBUI.scale(6))
            val maxText = entries.maxOfOrNull { metrics.stringWidth(it.title) } ?: 0
            val scrollbar = (content as? JScrollPane)?.verticalScrollBar?.preferredSize?.width ?: 0
            (maxText + JBUI.scale(56) + scrollbar).coerceIn(JBUI.scale(112), JBUI.scale(320))
        } else {
            list.fixedCellHeight = metrics.height + JBUI.scale(UnderstandingUiMetrics.ROW_VERTICAL_PADDING * 2)
            val contentWidth = entries.maxOfOrNull {
                metrics.stringWidth(it.title) + JBUI.scale(indent(it.depth) +
                    UnderstandingUiMetrics.ROW_HORIZONTAL_PADDING * 2 + 64)
            } ?: 0
            contentWidth.coerceIn(JBUI.scale(UnderstandingUiMetrics.POPUP_MIN_WIDTH),
                JBUI.scale(UnderstandingUiMetrics.POPUP_MAX_WIDTH))
        }
        val rows = entries.size.coerceIn(1, UnderstandingUiMetrics.POPUP_VISIBLE_ROWS)
        content.preferredSize = Dimension(width, list.fixedCellHeight * rows)
        revalidate()
        repaint()
    }

    override fun close() = fonts.close()
}

private fun indent(depth: Int): Int = depth.coerceIn(0, 8) * 16

private class HierarchyRowRenderer : JPanel(BorderLayout(JBUI.scale(UnderstandingUiMetrics.GAP), 0)),
    ListCellRenderer<DiagramHierarchyItem> {
    private val title = JLabel().apply { putClientProperty("html.disable", true) }
    private val current = JLabel("当前")
    private var selected = false

    init {
        isOpaque = false
        add(title, BorderLayout.CENTER)
        add(current, BorderLayout.EAST)
    }

    override fun getListCellRendererComponent(list: JList<out DiagramHierarchyItem>, value: DiagramHierarchyItem,
        index: Int, isSelected: Boolean, cellHasFocus: Boolean): Component {
        selected = isSelected
        border = JBUI.Borders.empty(UnderstandingUiMetrics.ROW_VERTICAL_PADDING,
            UnderstandingUiMetrics.ROW_HORIZONTAL_PADDING + indent(value.depth),
            UnderstandingUiMetrics.ROW_VERTICAL_PADDING, UnderstandingUiMetrics.ROW_HORIZONTAL_PADDING)
        title.font = list.font
        current.font = list.font
        title.text = value.title
        title.icon = GraphControlIcon(when {
            value.depth == 0 -> GraphControlIconKind.HIERARCHY
            else -> GraphControlIconKind.QUESTIONS
        })
        title.iconTextGap = JBUI.scale(UnderstandingUiMetrics.GAP)
        title.foreground = if (selected) UnderstandingUiStyle.listSelectionForeground else UnderstandingUiStyle.foreground
        current.foreground = if (selected) UnderstandingUiStyle.listSelectionForeground else UnderstandingUiStyle.accent
        current.isVisible = value.current
        getAccessibleContext().accessibleName = value.title + if (value.current) "，当前" else ""
        return this
    }

    override fun paintComponent(graphics: Graphics) {
        super.paintComponent(graphics)
        if (!selected) return
        val g = graphics.create() as Graphics2D
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.color = UnderstandingUiStyle.listSelection
            g.fillRoundRect(JBUI.scale(2), JBUI.scale(2), (width - JBUI.scale(4)).coerceAtLeast(0),
                (height - JBUI.scale(4)).coerceAtLeast(0), UnderstandingUiStyle.NODE_ARC, UnderstandingUiStyle.NODE_ARC)
        } finally { g.dispose() }
    }
}
