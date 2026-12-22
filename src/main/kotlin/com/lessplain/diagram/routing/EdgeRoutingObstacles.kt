package com.lessplain.diagram.routing

import com.lessplain.diagram.geometry.EDGE_CORNER_RADIUS
import com.lessplain.diagram.geometry.RoutingSegment
import com.lessplain.diagram.geometry.crossingPoint
import com.lessplain.diagram.geometry.PlacedEdge
import com.lessplain.diagram.geometry.PlacedNode
import java.awt.geom.Point2D
import java.awt.geom.Rectangle2D
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sign

private data class EdgeReservation(
    val edgeId: String,
    val bounds: Rectangle2D,
    val segment: RoutingSegment? = null,
)

/** 预留允许必要交叉，但拒绝遮住标签、箭头及长距离共线。 */
internal class EdgeRoutingObstacles(
    nodes: Collection<PlacedNode>,
    private val extras: List<Rectangle2D>,
    private val edgeObstacles: Map<String, List<Rectangle2D>> = emptyMap(),
    private val laneGap: Double = 8.0,
    private val minimumSharedRun: Double = 12.0,
    clusterBorders: Map<String, List<Rectangle2D>> = emptyMap(),
) {
    private val borders = ClusterBorderClearance(clusterBorders)

    /** 将边框两侧加入候选通道，边框只禁止贴边平行段，不作为实心障碍。 */
    fun clusterBounds(edgeId: String): List<Rectangle2D> = borders.bounds(edgeId)
    private val nodeIndex = RoutingSpatialIndex<Rectangle2D>().apply {
        nodes.forEach { add(it.bounds, it.bounds) }
    }
    private val interiors = RoutingSpatialIndex<Rectangle2D>().apply {
        nodes.forEach { add(it.bounds, interior(it.bounds)) }
    }
    private val edgeIndex = RoutingSpatialIndex<EdgeReservation>()
    private val blockedAreas = edgeObstacles.mapValues { (_, boxes) -> extras + boxes }
    private fun solids(id: String) = blockedAreas[id] ?: extras
    private val reservations = hashMapOf<String, List<EdgeReservation>>()

    fun add(edge: PlacedEdge) {
        val values = buildList {
            edge.segments.forEach { add(EdgeReservation(edge.edge.id, it.bounds, it)) }
            edge.resolvedLabelBounds?.let { add(EdgeReservation(edge.edge.id, it)) }
            add(EdgeReservation(edge.edge.id, edge.arrowPath.bounds2D))
        }
        reservations[edge.edge.id] = values
        values.forEach { edgeIndex.add(it.bounds, it) }
    }

    fun remove(id: String) {
        reservations.remove(id)?.forEach { edgeIndex.remove(it.bounds, it) }
    }

    private fun blocked(segment: RoutingSegment, id: String): Boolean {
        if (solids(id).any(segment::crosses) || borders.blocks(segment, id)) return true
        interiors.visit(segment.bounds) { if (segment.crosses(it)) return true }
        return false
    }

    /** 先检查圆角处理后一定保留的直段，跳过明显穿过障碍的候选。短段仍交由完整几何检查。 */
    fun blockedStraightRun(points: List<Point2D.Double>, id: String, skipEnds: Boolean = false): Boolean {
        val inset = if (skipEnds) 1 else 0
        for (i in (1 + inset)..(points.lastIndex - inset)) {
            if (blockedRun(points[i - 1], points[i], id)) return true
        }
        return false
    }

    fun blockedRun(a: Point2D.Double, b: Point2D.Double, id: String): Boolean {
        val dx = b.x - a.x
        val dy = b.y - a.y
        val trim = EDGE_CORNER_RADIUS + 0.01
        if (abs(dx) + abs(dy) <= 2 * trim || (dx != 0.0 && dy != 0.0)) return false
        val x = sign(dx) * trim
        val y = sign(dy) * trim
        return blocked(RoutingSegment(a.x + x, a.y + y, b.x - x, b.y - y), id)
    }

    fun crossesNode(edge: PlacedEdge) = edge.segments.any { blocked(it, edge.edge.id) }

    fun labelCrossesNode(edge: PlacedEdge): Boolean {
        val bounds = edge.resolvedLabelBounds ?: return false
        nodeIndex.visit(bounds) { if (it.intersects(bounds)) return true }
        return solids(edge.edge.id).any(bounds::intersects) || borders.blocksLabel(bounds, edge.edge.id)
    }

    /** 仅实际碰撞返回 ID，孤立交叉不属于布线缺陷。可行性检查在首个碰撞处返回。 */
    fun conflicts(edge: PlacedEdge): Set<String> = buildSet {
        visitConflicts(edge) { add(it) }
    }

    fun clearPath(edge: PlacedEdge): Boolean {
        if (crossesNode(edge)) return false
        visitConflicts(edge, checkLabel = false) { return false }
        return true
    }

    private inline fun visitConflicts(edge: PlacedEdge, checkLabel: Boolean = true, report: (String) -> Unit) {
        val id = edge.edge.id
        for (segment in edge.segments) {
            edgeIndex.visit(segment.bounds, laneGap) { other ->
                if (other.edgeId != id &&
                    (other.segment?.let { segment.sharedRun(it, laneGap) > minimumSharedRun }
                        ?: segment.crosses(other.bounds))) report(other.edgeId)
            }
        }
        if (checkLabel) edge.resolvedLabelBounds?.let { rectangleConflicts(id, it, report) }
        rectangleConflicts(id, edge.arrowPath.bounds2D, report)
    }

    private inline fun rectangleConflicts(id: String, bounds: Rectangle2D, report: (String) -> Unit) {
        edgeIndex.visit(bounds) {
            if (it.edgeId != id && (it.segment?.crosses(bounds) ?: bounds.intersects(it.bounds))) report(it.edgeId)
        }
    }

    fun crossingCount(edge: PlacedEdge): Int {
        var count = 0
        for (segment in edge.segments) edgeIndex.visit(segment.bounds) { other ->
            if (other.edgeId != edge.edge.id && other.segment?.let { crossingPoint(segment, it) } != null) count++
        }
        return count
    }

    fun labelCost(bounds: Rectangle2D, edgeId: String): Double {
        var cost = 0.0
        nodeIndex.visit(bounds) { if (it.intersects(bounds)) cost += 1_000_000.0 }
        for (box in solids(edgeId)) if (bounds.intersects(box)) cost += 1_000_000.0
        if (borders.blocksLabel(bounds, edgeId)) cost += 1_000_000.0
        edgeIndex.visit(bounds) {
            if (it.edgeId != edgeId && (it.segment?.crosses(bounds) ?: it.bounds.intersects(bounds))) cost += 100_000.0
        }
        return cost
    }

    fun collisionCost(edge: PlacedEdge): Double {
        val blocked = edge.segments.count { blocked(it, edge.edge.id) }
        return blocked * 1_000_000_000.0 + conflicts(edge).size * 100_000.0 +
            (edge.resolvedLabelBounds?.let { labelCost(it, edge.edge.id) +
                if (it.intersects(edge.arrowPath.bounds2D)) 100_000.0 else 0.0 } ?: 0.0)
    }

    /** 网格通道不能穿过内容，优先允许交叉而非长距离平行共线。 */
    fun corridorCost(segment: RoutingSegment, edgeId: String): Double {
        if (blocked(segment, edgeId)) return Double.POSITIVE_INFINITY
        var cost = 0.0
        edgeIndex.visit(segment.bounds, laneGap) { obstacle ->
            if (obstacle.edgeId != edgeId && (obstacle.segment?.let { segment.sharedRun(it, laneGap) > 0.01 }
                    ?: segment.crosses(obstacle.bounds))) cost += 100_000.0
        }
        return cost
    }

    /** 简单折线路径失败时，利用已有通道和标签边界提供替代网格通道。 */
    fun occupiedChannels(edgeId: String, horizontal: Boolean): DoubleArray {
        val channels = RoutingChannels(reservations.size * 8)
        for ((id, reserved) in reservations) {
            if (id == edgeId) continue
            for (area in reserved) {
                val line = area.segment
                if (line == null) {
                    val box = area.bounds
                    channels.add((if (horizontal) box.minY else box.minX) - 12)
                    channels.add((if (horizontal) box.maxY else box.maxX) + 12)
                } else {
                    val v = if (horizontal) line.y1 else line.x1
                    if (abs(v - (if (horizontal) line.y2 else line.x2)) < 0.01) {
                        channels.add(v - 12)
                        channels.add(v + 12)
                    }
                }
            }
        }
        return channels.sorted()
    }

    private fun interior(bounds: Rectangle2D): Rectangle2D = Rectangle2D.Double(
        bounds.x + 0.5, bounds.y + 0.5, max(0.0, bounds.width - 1), max(0.0, bounds.height - 1),
    )
}
