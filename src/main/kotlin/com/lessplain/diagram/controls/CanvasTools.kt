package com.lessplain.diagram.controls

import com.lessplain.diagram.CanvasLayers
import com.lessplain.diagram.UnderstandingDiagram
import com.lessplain.diagram.controls.DiagramToolbar.Companion.BUTTON_SIZE
import com.lessplain.diagram.controls.DiagramToolbar.Companion.GAP
import com.lessplain.diagram.controls.DiagramToolbar.Companion.INSET
import com.lessplain.diagram.controls.popup.DiagramHierarchyPopup
import com.lessplain.diagram.controls.popup.NavigationMenu
import com.lessplain.ui.components.UnderstandingUiStyle as Theme
import java.awt.Graphics
import java.awt.Graphics2D
import javax.swing.JButton
import javax.swing.Timer
import kotlin.math.roundToInt

/** 左上工具组只改变浮层边界，不改变画布焦点、布局或相机位置。 */
internal class CanvasTools(
    private val diagram: UnderstandingDiagram,
    private val bar: DiagramToolbar,
    zoomTools: List<JButton>,
) {
    private val layers get() = diagram.layers
    private var expanded = true
    private var progress = 1.0
    private var started = 0L
    private var from = 1.0
    private val timer = Timer(16) { animate() }
    private val handle = bar.button(CanvasToolIcon.HANDLE, "收起工具栏") { toggle() }
    private val mode = bar.button(CanvasToolIcon.STORY, "视角") { togglePerspectives() }
    val perspectives = DiagramHierarchyPopup(mode, {
        CanvasLayers.modes.mapIndexed { index, name -> DiagramHierarchyItem(name, 0, index, name == layers.mode) }
    }, NavigationMenu.PERSPECTIVES) { index ->
        val name = CanvasLayers.modes[index]
        if (name != layers.mode) changeView { layers.regroup(name) }
    }
    private val fold = bar.button(CanvasToolIcon.FOLD, "全部收起") { changeView(layers::foldAll) }
    private val expand = bar.button(CanvasToolIcon.EXPAND, "全部展开") { changeView(layers::expandAll) }
    private val links = bar.button(CanvasToolIcon.LINKS, "跨组连线") { layers.showConnections?.invoke(!layers.connectionsOpen) }
    private val map = bar.button(CanvasToolIcon.MAP, "小地图") {
        val minimap = diagram.minimap
        minimap.enabledByReader = !minimap.enabledByReader
        minimap.arrange()
        refresh()
        diagram.repaint()
    }
    private val auto = bar.button(CanvasToolIcon.AUTO, "缩小时折叠") {
        changeView { layers.semanticZoom = !layers.semanticZoom }
    }
    private val buttons = listOf(handle) + zoomTools + listOf(mode, fold, expand, links, map, auto)

    init {
        buttons.forEach(bar::add)
        refresh()
    }

    private fun changeView(change: () -> Unit) {
        change()
        refresh()
        diagram.queueViewportSave()
    }

    private fun JButton.describe(name: String, hint: String = name) {
        accessibleContext.accessibleName = name
        toolTipText = hint
    }

    private fun togglePerspectives() { perspectives.toggle() }

    fun refresh() {
        mode.icon = CanvasToolIcon.mode(layers.mode)
        mode.describe("视角", "视角 · ${layers.mode}")
        fold.isEnabled = diagram.clusters.isNotEmpty()
        expand.isEnabled = fold.isEnabled
        links.isEnabled = diagram.layout.connections.isNotEmpty() && layers.showConnections != null
        links.isSelected = layers.connectionsOpen
        map.isSelected = diagram.minimap.enabledByReader
        auto.isSelected = layers.semanticZoom
        for (button in listOf(map, auto)) {
            button.toolTipText = button.accessibleContext.accessibleName + if (button.isSelected) " · 已开启" else " · 已关闭"
        }
    }

    private fun toggle() {
        expanded = !expanded
        handle.describe(if (expanded) "收起工具栏" else "展开工具栏")
        perspectives.close()
        from = progress
        started = System.nanoTime()
        if (bar.isShowing && !java.lang.Boolean.getBoolean("lessplain.reduceMotion")) timer.restart()
        else animate(finish = true)
    }

    private fun animate(finish: Boolean = false) {
        val t = if (finish || !bar.isShowing) 1.0 else ((System.nanoTime() - started) / 180_000_000.0).coerceIn(0.0, 1.0)
        val target = if (expanded) 1.0 else 0.0
        progress = from + (target - from) * t * t * (3 - 2 * t)
        if (t == 1.0) timer.stop()
        arrange(diagram.width)
        diagram.controls.arrangeSide(diagram.width, diagram.height)
        diagram.repaint()
    }

    fun arrange(width: Int) {
        val inset = minOf(INSET, (width / 12).coerceAtLeast(0))
        val available = (width - inset * 2).coerceAtLeast(1)
        val size = minOf(BUTTON_SIZE, available)
        val stride = size + GAP
        val capacity = (available + GAP) / stride
        val columns = when {
            capacity >= buttons.size -> buttons.size
            capacity >= 6 -> 6
            else -> capacity
        }
        val rows = (buttons.size + columns - 1) / columns
        val top = diagram.header.y + diagram.header.height + 3
        val w = size + ((columns - 1) * stride * progress).roundToInt()
        val h = size + ((rows - 1) * stride * progress).roundToInt()
        bar.setBounds(inset, top, w, h)
        handle.iconRotation = Math.PI * (1 - progress)
        buttons.forEachIndexed { i, b ->
            b.isVisible = i == 0 || progress > 0
            b.isFocusable = i == 0 || expanded
            b.setBounds(i % columns * stride, i / columns * stride, size, size)
        }
    }

    fun paintDividers(graphics: Graphics) {
        val g = graphics.create() as Graphics2D
        try {
            g.color = Theme.toolbarBorder
            for (button in listOf(handle, mode, links)) {
                val x = button.x + button.width
                if (x < bar.width) g.drawLine(x, button.y + 8, x, button.y + button.height - 8)
            }
        } finally {
            g.dispose()
        }
    }

    fun dispose() {
        timer.stop()
        perspectives.dispose()
    }
}
