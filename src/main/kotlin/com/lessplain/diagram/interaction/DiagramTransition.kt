package com.lessplain.diagram.interaction

import com.lessplain.diagram.UnderstandingDiagram
import com.lessplain.diagram.geometry.PlacedEdge
import com.lessplain.diagram.geometry.UnderstandingGraphLayout
import java.awt.geom.Path2D
import java.awt.geom.PathIterator
import java.awt.geom.Point2D
import java.awt.geom.Rectangle2D
import javax.swing.Timer

/** 两次排版之间只绘制插值帧。自动排版、用户拖动位置和保存的视口始终使用终态。 */
internal class DiagramTransition(private val diagram: UnderstandingDiagram) {
    private val clock = UnderstandingCameraMotion(0.0, 0.0)
    private var interpolate: ((Double) -> UnderstandingGraphLayout)? = null
    private var zoomDelta = 0.0
    private var progress = 1.0
    private val timer = Timer(16) {
        val now = System.nanoTime()
        if (!canPlay() || clock.isFinished(now)) stop()
        else {
            progress = clock.positionAt(now).x
            frame = interpolate?.invoke(progress)
        }
        diagram.repaint()
    }
    var frame: UnderstandingGraphLayout? = null
        private set
    val layoutProgress get() = if (frame == null) 1.0 else progress.coerceIn(0.0, 1.0)
    val zoomFactor get() = 1.0 + zoomDelta * (1.0 - progress)

    private fun canPlay() = diagram.isShowing && !diagram.disposed &&
        !java.lang.Boolean.getBoolean("lessplain.reduceMotion")

    fun start(before: UnderstandingGraphLayout, after: UnderstandingGraphLayout, initialZoom: Double = diagram.zoom) {
        stop()
        if (!canPlay() || before.nodes.isEmpty() || before === after ||
            after.nodes.size > 150 || after.edges.size > 240) return
        zoomDelta = initialZoom / diagram.zoom - 1.0
        val frames = LayoutFrames(before, after)
        interpolate = frames::at
        frame = before
        startClock()
    }

    var arrival: Boolean? = null

    fun arrive() {
        val returning = arrival ?: return
        arrival = null
        stop()
        if (!canPlay()) return
        zoomDelta = if (returning) 0.09 else -0.09
        startClock()
    }

    private fun startClock() {
        progress = 0.0
        clock.retarget(0.0, 0.0, 1.0, 0.0, System.nanoTime())
        timer.start()
    }

    fun stop() {
        timer.stop()
        interpolate = null
        frame = null
        zoomDelta = 0.0
        progress = 1.0
    }
}

/** 曲线只在切换开始时拆成折线。相邻帧复用采样，端点分别跟随原来的出入端口。 */
internal class LayoutFrames(private val from: UnderstandingGraphLayout, private val to: UnderstandingGraphLayout) {
    private val routes = to.edges.map { edge ->
        val old = from.edgesById[edge.edge.id] ?: from.nodes[edge.edge.from]?.bounds?.takeIf { it.isEmpty }?.let { origin ->
            // 收起时没有组内边，重新展开时连线与节点一起从摘要位置伸出。
            edge.copy(path = Path2D.Double().apply { moveTo(origin.x, origin.y) },
                arrowX = origin.x, arrowY = origin.y, labelX = origin.x, labelY = origin.y)
        } ?: edge
        EdgeFrames(old, edge)
    }

    fun at(t: Double): UnderstandingGraphLayout {
        if (t <= 0) return from
        if (t >= 1) return to
        val nodes = to.nodes.mapValues { (id, target) ->
            val previous = from.nodes[id] ?: return@mapValues target
            if (target.bounds.isEmpty) return@mapValues target
            val bounds = mix(previous.bounds, target.bounds, t)
            target.copy(bounds = bounds, reveal = if (previous.bounds.isEmpty) t else 1.0)
        }
        val groups = to.clusters.map { group ->
            val old = from.clusters.firstOrNull { it.id == group.id && it.nodeIds == group.nodeIds }
            val origin = old?.bounds ?: Rectangle2D.Double().apply {
                val members = group.nodeIds.mapNotNull { from.nodes[it]?.bounds }
                setRect(members.firstOrNull() ?: group.bounds)
                members.drop(1).forEach { add(it) }
            }
            group.copy(bounds = mix(origin, group.bounds, t))
        }
        return UnderstandingGraphLayout(nodes, routes.map { it.at(t) }, mix(from.bounds, to.bounds, t), groups)
    }

    private fun mix(a: Rectangle2D, b: Rectangle2D, t: Double) = Rectangle2D.Double(
        a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t,
        a.width + (b.width - a.width) * t, a.height + (b.height - a.height) * t,
    )
}

private class EdgeFrames(private val old: PlacedEdge, private val target: PlacedEdge) {
    private val start = points(old)
    private val end = points(target)
    private val count = maxOf(start.size, end.size, 2)

    private fun points(edge: PlacedEdge): List<Point2D.Double> = buildList {
        val path = edge.path.getPathIterator(null, 1.0)
        val xy = DoubleArray(6)
        while (!path.isDone) {
            if (path.currentSegment(xy) != PathIterator.SEG_CLOSE) add(Point2D.Double(xy[0], xy[1]))
            path.next()
        }
        if (isEmpty()) add(Point2D.Double(edge.arrowX, edge.arrowY))
    }

    fun at(t: Double): PlacedEdge {
        fun mix(a: Double, b: Double) = a + (b - a) * t
        val path = Path2D.Double()
        for (i in 0 until count) {
            val a = start[i * start.lastIndex / (count - 1)]
            val b = end[i * end.lastIndex / (count - 1)]
            val x = mix(a.x, b.x)
            val y = mix(a.y, b.y)
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        return target.copy(
            path = path,
            arrowX = mix(old.arrowX, target.arrowX), arrowY = mix(old.arrowY, target.arrowY),
            arrowDx = mix(old.arrowDx, target.arrowDx), arrowDy = mix(old.arrowDy, target.arrowDy),
            labelX = mix(old.labelX, target.labelX), labelY = mix(old.labelY, target.labelY), labelBounds = null,
        )
    }
}
