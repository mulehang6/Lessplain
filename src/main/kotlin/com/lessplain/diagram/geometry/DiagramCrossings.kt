package com.lessplain.diagram.geometry

import java.awt.geom.Point2D
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

internal data class DiagramCrossing(val firstEdgeId: String, val secondEdgeId: String, val point: Point2D.Double)

/** 交叉仅指线段内部相交，不包含共用端点或逻辑分支。 */
internal fun diagramCrossings(edges: List<PlacedEdge>): List<DiagramCrossing> = buildList {
    for (firstIndex in edges.indices) {
        val first = edges[firstIndex]
        for (secondIndex in firstIndex + 1 until edges.size) {
            val second = edges[secondIndex]
            if (!first.paintBounds.intersects(second.paintBounds)) continue
            val points = linkedSetOf<Pair<Double, Double>>()
            for (a in first.segments) for (b in second.segments) {
                crossingPoint(a, b)?.let(points::add)
            }
            points.forEach { (x, y) -> add(DiagramCrossing(first.edge.id, second.edge.id, Point2D.Double(x, y))) }
        }
    }
}

/** 计分与绘制使用同一套桥接条件。 */
internal fun crossingPoint(a: RoutingSegment, b: RoutingSegment): Pair<Double, Double>? {
    val h = if (abs(a.y1 - a.y2) < 0.01) a else if (abs(b.y1 - b.y2) < 0.01) b else return null
    val v = if (h === a) b else a
    if (abs(v.x1 - v.x2) >= 0.01) return null
    val x = v.x1
    val y = h.y1
    return if (x > min(h.x1, h.x2) + 5 && x < max(h.x1, h.x2) - 5 &&
        y > min(v.y1, v.y2) + 5 && y < max(v.y1, v.y2) - 5) x to y else null
}
