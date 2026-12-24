package com.lessplain.diagram.layout

import com.lessplain.core.background.LatestBackgroundRead
import com.lessplain.diagram.UnderstandingDiagram
import com.lessplain.diagram.geometry.LayoutDirection
import com.lessplain.diagram.geometry.PlacedEdge
import com.lessplain.diagram.geometry.UnderstandingGraphLayout
import com.lessplain.ide.canvas.GraphNodePosition
import java.awt.geom.AffineTransform
import java.awt.geom.Path2D
import java.awt.geom.Point2D
import java.awt.geom.Rectangle2D

/** 自动几何始终不变。拖动时只预览节点与关联线，释放鼠标或恢复保存位置时才后台避障。 */
internal class ManualLayout(
    private val diagram: UnderstandingDiagram,
    coordinator: DiagramLayoutCoordinator,
    private val onFailure: (Throwable) -> Unit,
) : AutoCloseable {
    private var base = diagram.layout
    private val saved = mutableMapOf<LayoutDirection, Map<String, GraphNodePosition>>()
    var positions = emptyMap<String, GraphNodePosition>()
        private set
    var preview: UnderstandingGraphLayout? = null
        private set
    private var submitted: UnderstandingGraphLayout? = null
    private val routing = LatestBackgroundRead(coordinator::dispatchPlacement) { result ->
        if (submitted != null && diagram.layout === submitted) {
            result.onSuccess {
                preview = null
                diagram.layout = it
                diagram.minimap.arrange()
            }.onFailure(onFailure)
            diagram.repaint()
        }
        submitted = null
    }

    fun install(automatic: UnderstandingGraphLayout) {
        base = automatic
        diagram.layout = automatic
        preview = null
        positions = emptyMap()
        update(saved[diagram.activeDirection].orEmpty())
    }

    fun remember(direction: LayoutDirection, value: Map<String, GraphNodePosition>) {
        saved[direction] = value
    }

    fun update(value: Map<String, GraphNodePosition>, dragging: Boolean = false) {
        if (diagram.layers.perspective != null) return
        if (!diagram.layoutReady || diagram.details.node != null || diagram.layers.compactIds.isNotEmpty() ||
            base.clusters.any { it.compact }) {
            saved[diagram.activeDirection] = value
            positions = value
            return
        }
        val valid = value.filter { (id, point) -> id in base.nodes && point.x.isFinite() && point.y.isFinite() }
        if (positions == valid) return
        saved[diagram.activeDirection] = valid
        positions = valid
        preview = if (valid.isEmpty()) null else previewPositions(base, valid)
        diagram.layout = preview ?: base
        if (!dragging) finish()
        diagram.repaint()
    }

    fun finish() {
        submitted = preview ?: return
        val original = base
        val snapshot = positions
        routing.request {
            positionUnderstandingNodes(diagram.record.graph, original,
                snapshot.mapValues { (_, p) -> Point2D.Double(p.x, p.y) })
        }
    }

    override fun close() {
        routing.close()
        submitted = null
        preview = null
        saved.clear()
    }
}

/** 预览只平移端口。保留自环的形状，其余线用曲线连接原来的出入端口。 */
internal fun previewPositions(
    base: UnderstandingGraphLayout,
    positions: Map<String, GraphNodePosition>,
): UnderstandingGraphLayout {
    val nodes = base.nodes.toMutableMap()
    val bounds = Rectangle2D.Double().apply { setRect(base.bounds) }
    for ((id, point) in positions) {
        val old = nodes.getValue(id)
        val box = Rectangle2D.Double(point.x, point.y, old.bounds.width, old.bounds.height)
        bounds.add(box)
        nodes[id] = old.copy(bounds = box)
    }
    fun move(edge: PlacedEdge): PlacedEdge {
        val source = edge.edge.from
        val target = edge.edge.to
        if (source !in positions && target !in positions) return edge
        val a = base.nodes.getValue(source).bounds
        val b = base.nodes.getValue(target).bounds
        val dx = nodes.getValue(source).bounds.x - a.x
        val dy = nodes.getValue(source).bounds.y - a.y
        val ex = nodes.getValue(target).bounds.x - b.x
        val ey = nodes.getValue(target).bounds.y - b.y
        val x = edge.arrowX + ex
        val y = edge.arrowY + ey
        val path = if (dx == ex && dy == ey) {
            Path2D.Double(edge.path, AffineTransform.getTranslateInstance(dx, dy))
        } else {
            val first = edge.segments.firstOrNull() ?: return edge
            val sx = first.x1 + dx
            val sy = first.y1 + dy
            val length = kotlin.math.hypot(edge.arrowDx, edge.arrowDy).coerceAtLeast(0.01)
            val bend = (Point2D.distance(sx, sy, x, y) / 2).coerceIn(12.0, 100.0)
            Path2D.Double().apply {
                moveTo(sx, sy)
                curveTo(sx + (first.x2 - first.x1) / first.length * bend,
                    sy + (first.y2 - first.y1) / first.length * bend,
                    x - edge.arrowDx / length * bend, y - edge.arrowDy / length * bend, x, y)
            }
        }
        return edge.copy(path = path, arrowX = x, arrowY = y,
            labelX = edge.labelX + (dx + ex) / 2, labelY = edge.labelY + (dy + ey) / 2, labelBounds = null)
    }
    return base.copy(nodes = nodes, edges = base.edges.map(::move), bounds = bounds)
}
