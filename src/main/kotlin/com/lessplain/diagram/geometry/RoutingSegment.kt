package com.lessplain.diagram.geometry

import java.awt.geom.FlatteningPathIterator
import java.awt.geom.PathIterator
import java.awt.geom.Rectangle2D
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** 障碍检查保留直线段上的短圆角，不展平整个画布。 */
internal data class RoutingSegment(val x1: Double, val y1: Double, val x2: Double, val y2: Double) {
    val length: Double = when {
        x1 == x2 -> abs(y2 - y1)
        y1 == y2 -> abs(x2 - x1)
        else -> kotlin.math.hypot(x2 - x1, y2 - y1)
    }
    val bounds: Rectangle2D.Double get() = Rectangle2D.Double(
        min(x1, x2) - 4, min(y1, y2) - 4, abs(x2 - x1) + 8, abs(y2 - y1) + 8,
    )

    /** 间隔小于八个图像素的长平行线段无法独立辨认。 */
    fun sharedRun(other: RoutingSegment, gap: Double = 8.0): Double = when {
        abs(y1 - y2) < 0.01 && abs(other.y1 - other.y2) < 0.01 && abs(y1 - other.y1) < gap - 0.01 ->
            max(0.0, min(max(x1, x2), max(other.x1, other.x2)) - max(min(x1, x2), min(other.x1, other.x2)))
        abs(x1 - x2) < 0.01 && abs(other.x1 - other.x2) < 0.01 && abs(x1 - other.x1) < gap - 0.01 ->
            max(0.0, min(max(y1, y2), max(other.y1, other.y2)) - max(min(y1, y2), min(other.y1, other.y2)))
        else -> 0.0
    }

    /** 保持 Rectangle2D 的闭边界语义。直段占绝大多数，仅圆角的斜段需要裁线。 */
    fun crosses(rectangle: Rectangle2D): Boolean {
        if (rectangle.isEmpty || max(x1, x2) < rectangle.minX || min(x1, x2) > rectangle.maxX ||
            max(y1, y2) < rectangle.minY || min(y1, y2) > rectangle.maxY) return false
        return x1 == x2 || y1 == y2 || rectangle.intersectsLine(x1, y1, x2, y2)
    }
}

/** 冲突检测、标签放置和布线质量测试共用的几何规则。 */
internal fun routingSegments(edge: PlacedEdge): List<RoutingSegment> {
    val iterator = FlatteningPathIterator(edge.path.getPathIterator(null), 1.0)
    val coordinates = DoubleArray(6)
    var x = 0.0
    var y = 0.0
    return buildList {
        while (!iterator.isDone) {
            val kind = iterator.currentSegment(coordinates)
            if (kind == PathIterator.SEG_LINETO) {
                val segment = RoutingSegment(x, y, coordinates[0], coordinates[1])
                if (segment.length > 0.01) add(segment)
            }
            x = coordinates[0]
            y = coordinates[1]
            iterator.next()
        }
    }
}
