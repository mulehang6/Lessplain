package com.lessplain.diagram.geometry

import java.awt.geom.Point2D
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

internal data class DiagramCrossing(val firstEdgeId: String, val secondEdgeId: String, val point: Point2D.Double)

/**
 * 只比较包围盒可能重叠的边。沿跨度更大的轴扫描，保留输入顺序作为桥接优先级的平局规则。
 * 同一对边可多次交叉，圆角拆段造成的重复点只保留一次。
 */
internal fun diagramCrossings(edges: List<PlacedEdge>): List<DiagramCrossing> {
    if (edges.size < 2) return emptyList()
    val boxes = Array(edges.size) { edges[it].paintBounds }
    val width = boxes.maxOf { it.maxX } - boxes.minOf { it.minX }
    val height = boxes.maxOf { it.maxY } - boxes.minOf { it.minY }
    val vertical = height > width
    val starts = DoubleArray(edges.size) { if (vertical) boxes[it].minY else boxes[it].minX }
    val order = edges.indices.sortedBy { starts[it] }
    val hits = Array<MutableList<Intersection>?>(edges.size) { null }
    for (i in order.indices) {
        val a = order[i]
        val end = if (vertical) boxes[a].maxY else boxes[a].maxX
        for (j in i + 1 until order.size) {
            val b = order[j]
            if (starts[b] >= end) break
            if (!boxes[a].intersects(boxes[b])) continue
            val first = min(a, b)
            val second = max(a, b)
            val left = edges[first]
            val right = edges[second]
            val before = hits[first]?.size ?: 0
            for (one in left.segments) for (two in right.segments) {
                val (x, y) = crossingPoint(one, two) ?: continue
                val row = hits[first] ?: ArrayList<Intersection>().also { hits[first] = it }
                if ((before until row.size).any { row[it].point.x == x && row[it].point.y == y }) continue
                row.add(Intersection(second, Point2D.Double(x, y)))
            }
        }
    }
    return buildList {
        hits.forEachIndexed { first, row ->
            if (row != null) {
                row.sortBy { it.second }
                for (hit in row) add(DiagramCrossing(edges[first].edge.id, edges[hit.second].edge.id, hit.point))
            }
        }
    }
}

private class Intersection(val second: Int, val point: Point2D.Double)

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
