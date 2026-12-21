package com.lessplain.diagram.geometry

import java.awt.geom.Point2D
import java.awt.geom.Rectangle2D
import kotlin.math.abs

/** 来去方向取自当前布局中的实际折线，收起后沿用真实边的身份。 */
internal data class FramePort(val point: Point2D.Double, val dx: Double, val dy: Double)

internal data class ClusterConnection(val line: PlacedEdge, val from: PlacedCluster, val to: PlacedCluster) {
    val exit: FramePort? by lazy { boundary(line.segments, from.bounds, true) }
    val entry: FramePort? by lazy { boundary(line.segments.asReversed(), to.bounds, false) }
}

internal fun groupConnections(layout: UnderstandingGraphLayout): Map<String, ClusterConnection> {
    if (layout.clusters.size < 2) return emptyMap()
    val owners = layout.clusters.flatMap { c -> c.nodeIds.map { it to c } }.toMap()
    return buildMap {
        for (line in layout.edges) {
            val from = owners[line.edge.from] ?: continue
            val to = owners[line.edge.to] ?: continue
            if (from !== to) put(line.edge.id, ClusterConnection(line, from, to))
        }
    }
}

/** 出发沿路径正向求第一次离框，到达反向求最后一次入框，保留线段原方向。 */
private fun boundary(parts: List<RoutingSegment>, box: Rectangle2D, exit: Boolean): FramePort? {
    for (s in parts) {
        val x = if (exit) s.x1 else s.x2
        val y = if (exit) s.y1 else s.y2
        val dx = (if (exit) s.x2 else s.x1) - x
        val dy = (if (exit) s.y2 else s.y1) - y
        fun limit(a: Double, d: Double, min: Double, max: Double) = when {
            abs(d) < 1e-8 -> Double.POSITIVE_INFINITY
            d > 0 -> (max - a) / d
            else -> (min - a) / d
        }
        val t = minOf(limit(x, dx, box.minX, box.maxX), limit(y, dy, box.minY, box.maxY))
        if (t in 0.0..1.0) {
            val sign = if (exit) 1.0 else -1.0
            return FramePort(Point2D.Double(x + dx * t, y + dy * t), sign * dx / s.length, sign * dy / s.length)
        }
    }
    return null
}
