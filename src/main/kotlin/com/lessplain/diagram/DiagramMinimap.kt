package com.lessplain.diagram

import com.lessplain.diagram.geometry.UnderstandingGraphLayout
import com.lessplain.diagram.viewport.moveCameraTo
import com.lessplain.ui.components.UnderstandingUiStyle as Theme
import java.awt.*
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.geom.Point2D
import java.awt.geom.Rectangle2D
import javax.swing.JPanel
import kotlin.math.min

/** 同一等比变换用于视口框、指针反算和缩略节点，不修改 ELK 布局。 */
internal class MapProjection(val world: Rectangle2D, width: Int, height: Int) {
    val scale = min((width - 16.0) / world.width.coerceAtLeast(1.0),
        (height - 16.0) / world.height.coerceAtLeast(1.0)).coerceAtLeast(1e-9)
    private val dx = width / 2.0 - world.centerX * scale
    private val dy = height / 2.0 - world.centerY * scale
    fun project(b: Rectangle2D) = Rectangle2D.Double(dx + scale * b.x, dy + scale * b.y,
        (scale * b.width).coerceAtLeast(1.5), (scale * b.height).coerceAtLeast(1.5))
    fun project(path: Shape): Shape = java.awt.geom.AffineTransform(scale, 0.0, 0.0, scale, dx, dy)
        .createTransformedShape(path)
    fun inverse(p: Point2D) = Point2D.Double(
        ((p.x - dx) / scale).coerceIn(world.minX, world.maxX),
        ((p.y - dy) / scale).coerceIn(world.minY, world.maxY),
    )
}

internal class DiagramMinimap(private val diagram: UnderstandingDiagram) : JPanel() {
    private var offset = Point2D.Double()
    var enabledByReader = true
    /** 缩放和平移只改变视口。节点位置、折叠或尺寸变化后按新布局重新投影。 */
    private class Snapshot(val layout: UnderstandingGraphLayout, val width: Int, val height: Int) {
        val projection = MapProjection(layout.bounds, width, height)
        val nodes = layout.nodes.mapValues { projection.project(it.value.bounds) }
        val groups = layout.clusters.map { projection.project(it.bounds) }
        val dots = java.awt.geom.Path2D.Double().apply {
            for ((id, box) in nodes) {
                if (!layout.nodes.getValue(id).bounds.isEmpty) append(box, false)
            }
        }
    }

    private var cached: Snapshot? = null
    private fun snapshot(): Snapshot {
        val old = cached
        if (old != null && old.layout === diagram.layout && old.width == width && old.height == height) return old
        return Snapshot(diagram.layout, width, height).also { cached = it }
    }
    private val map get() = snapshot().projection
    private val viewport get() = with(diagram) {
        Rectangle2D.Double(centerX - width / zoom / 2, centerY - height / zoom / 2, width / zoom, height / zoom)
    }

    init {
        isOpaque = false
        cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        toolTipText = "单击跳转 · 拖动视口 · 右键隐藏"
        getAccessibleContext().accessibleName = "全图与当前视口"
        val mouse = object : MouseAdapter() {
            override fun mousePressed(e: MouseEvent) {
                if (e.button == MouseEvent.BUTTON3) {
                    enabledByReader = false
                    diagram.controls.refreshTools()
                    isVisible = false
                    return
                }
                if (e.button != MouseEvent.BUTTON1) return
                val p = map.inverse(e.point)
                diagram.cameraTimer.stop()
                offset = if (viewport.contains(p)) Point2D.Double(diagram.centerX - p.x, diagram.centerY - p.y)
                    else Point2D.Double().also { diagram.moveCameraTo(p.x, p.y) }
            }

            override fun mouseDragged(e: MouseEvent) {
                if (e.modifiersEx and MouseEvent.BUTTON1_DOWN_MASK == 0) return
                val p = map.inverse(e.point)
                diagram.cameraTimer.stop()
                diagram.centerX = p.x + offset.x
                diagram.centerY = p.y + offset.y
                diagram.queueViewportSave()
                diagram.repaint()
            }
        }
        addMouseListener(mouse)
        addMouseMotionListener(mouse)
    }

    fun arrange() {
        val bounds = diagram.layout.bounds
        val list = diagram.layout.changeList
        val w = if (list) 44 else (diagram.width / 4).coerceIn(100, if (bounds.height > 1.4 * bounds.width) 106 else 178)
        val h = (diagram.height / 5).coerceIn(70, 122)
        val side = diagram.controls.sideControls
        val right = if (side.y + side.height > diagram.height - h - 12) 50 else 12
        // 优先放在工具栏右侧，给画布下半区的分支和步骤让出空间。
        val top = !list && diagram.header.x + diagram.header.width + w + 26 < diagram.width && side.y >= h + 18
        setBounds(diagram.width - w - if (top) 12 else right, if (top) 12 else diagram.height - h - 12, w, h)
        val needed = if (list) {
            val available = diagram.height - diagram.controls.y - diagram.controls.height - 60
            (bounds.height - 2 * com.lessplain.diagram.layout.GRAPH_MARGIN) * diagram.zoom > available
        } else diagram.clusterCount > 1 || diagram.nodeIds.size >= 6 || !viewport.contains(bounds)
        isVisible = enabledByReader && diagram.layoutReady && diagram.width >= 360 && diagram.height >= 280 && needed
    }

    override fun paintComponent(graphics: Graphics) {
        val g = graphics.create() as Graphics2D
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.color = Theme.toolbar
            g.fillRoundRect(0, 0, width, height, 16, 16)
            g.color = Theme.toolbarBorder
            g.drawRoundRect(0, 0, width - 1, height - 1, 16, 16)
            val snapshot = snapshot()
            val m = snapshot.projection
            for (group in snapshot.groups) g.draw(group)
            g.color = Theme.muted
            g.fill(snapshot.dots)
            val selected = diagram.currentNodeId
            if (selected != null && snapshot.layout.nodes[selected]?.bounds?.isEmpty == false) {
                g.color = Theme.graphSelection
                g.fill(snapshot.nodes.getValue(selected))
            }
            diagram.layout.connections[diagram.layers.activeLink]?.let { link ->
                g.stroke = BasicStroke(1.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                g.color = Theme.accent
                g.draw(m.project(link.line.path))
                listOf(link.line.edge.from, link.line.edge.to).forEach { id ->
                    val node = snapshot.nodes.getValue(id)
                    g.fillOval(node.centerX.toInt() - 2, node.centerY.toInt() - 2, 5, 5)
                }
            }
            val box = m.project(viewport).createIntersection(Rectangle(3, 3, width - 6, height - 6))
            if (!box.isEmpty) {
                g.color = Theme.alpha(Theme.accent, 40)
                g.fill(box)
                g.color = Theme.accent
                g.stroke = BasicStroke(1.6f)
                g.draw(box)
            }
        } finally {
            g.dispose()
        }
    }
}
