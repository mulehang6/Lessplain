package com.lessplain.diagram.routing

import com.lessplain.diagram.geometry.RoutingSegment
import com.lessplain.diagram.geometry.crossingPoint
import com.lessplain.diagram.geometry.PlacedEdge
import com.lessplain.diagram.geometry.PlacedNode
import java.awt.geom.Rectangle2D
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max

/** 为独立线段建立索引，避免使用整条边的大边界框，使密集图检查保持局部化。 */
private class RoutingSpatialIndex<T> {
    private val cells = hashMapOf<Pair<Int, Int>, MutableSet<T>>()

    fun add(bounds: Rectangle2D, value: T) {
        eachCell(bounds) { key -> cells.getOrPut(key) { linkedSetOf() }.add(value) }
    }

    fun remove(bounds: Rectangle2D, value: T) {
        eachCell(bounds) { key ->
            cells[key]?.let { values ->
                values.remove(value)
                if (values.isEmpty()) cells.remove(key)
            }
        }
    }

    fun query(bounds: Rectangle2D): Set<T> = buildSet {
        eachCell(bounds) { key -> cells[key]?.let(::addAll) }
    }

    private inline fun eachCell(bounds: Rectangle2D, visit: (Pair<Int, Int>) -> Unit) {
        for (x in floor(bounds.minX / 160).toInt()..floor(bounds.maxX / 160).toInt()) {
            for (y in floor(bounds.minY / 160).toInt()..floor(bounds.maxY / 160).toInt()) visit(x to y)
        }
    }
}

private data class EdgeReservation(
    val edgeId: String,
    val bounds: Rectangle2D,
    val segment: RoutingSegment? = null,
    val label: Boolean = false,
    val arrow: Boolean = false,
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
    private val nodeIndex = RoutingSpatialIndex<PlacedNode>().apply {
        nodes.forEach { add(it.bounds, it) }
    }
    private val edgeIndex = RoutingSpatialIndex<EdgeReservation>()
    private val reservations = hashMapOf<String, List<EdgeReservation>>()

    fun add(edge: PlacedEdge) {
        val values = buildList {
            edge.segments.forEach { add(EdgeReservation(edge.edge.id, it.bounds, it)) }
            edge.resolvedLabelBounds?.let { add(EdgeReservation(edge.edge.id, it, label = true)) }
            add(EdgeReservation(edge.edge.id, edge.arrowPath.bounds2D, arrow = true))
        }
        reservations[edge.edge.id] = values
        values.forEach { edgeIndex.add(it.bounds, it) }
    }

    fun remove(id: String) {
        reservations.remove(id)?.forEach { edgeIndex.remove(it.bounds, it) }
    }

    fun crossesNode(edge: PlacedEdge): Boolean = edge.segments.any { segment ->
        nodeIndex.query(segment.bounds).any { node -> segment.crosses(interior(node.bounds)) } ||
            (extras + edgeObstacles[edge.edge.id].orEmpty()).any(segment::crosses) ||
            borders.blocks(segment, edge.edge.id)
    }

    fun labelCrossesNode(edge: PlacedEdge): Boolean = edge.resolvedLabelBounds?.let { bounds ->
        nodeIndex.query(bounds).any { it.bounds.intersects(bounds) } ||
            (extras + edgeObstacles[edge.edge.id].orEmpty()).any(bounds::intersects) ||
            borders.blocksLabel(bounds, edge.edge.id)
    } == true

    /** 仅实际碰撞返回 ID，孤立交叉不属于布线缺陷。 */
    fun conflicts(edge: PlacedEdge): Set<String> = buildSet {
        edge.segments.forEach { segment ->
            edgeIndex.query(queryBounds(segment)).filter { it.edgeId != edge.edge.id }.forEach { obstacle ->
                if (obstacle.segment?.let { segment.sharedRun(it, laneGap) > minimumSharedRun } == true ||
                    (obstacle.label || obstacle.arrow) && segment.crosses(obstacle.bounds)) add(obstacle.edgeId)
            }
        }
        edge.resolvedLabelBounds?.let { label ->
            edgeIndex.query(label).filter { it.edgeId != edge.edge.id }.forEach { obstacle ->
                if (obstacle.segment?.crosses(label) ?: label.intersects(obstacle.bounds)) add(obstacle.edgeId)
            }
        }
        val arrow = edge.arrowPath.bounds2D
        edgeIndex.query(arrow).filter { it.edgeId != edge.edge.id }.forEach {
            if (it.segment?.crosses(arrow) ?: arrow.intersects(it.bounds)) add(it.edgeId)
        }
    }

    /** 对正常交叉单独计数，避免把必要的交叉当成共线或遮挡。 */
    fun crossingCount(edge: PlacedEdge): Int = edge.segments.sumOf { segment ->
        edgeIndex.query(segment.bounds).count { other ->
            other.edgeId != edge.edge.id && other.segment?.let { crossingPoint(segment, it) } != null
        }
    }

    fun labelCost(bounds: Rectangle2D, edgeId: String): Double {
        val blocked = nodeIndex.query(bounds).count { it.bounds.intersects(bounds) } +
            (extras + edgeObstacles[edgeId].orEmpty()).count(bounds::intersects) +
            if (borders.blocksLabel(bounds, edgeId)) 1 else 0
        val occupied = edgeIndex.query(bounds).count {
            it.edgeId != edgeId && (it.segment?.crosses(bounds) ?: it.bounds.intersects(bounds))
        }
        return blocked * 1_000_000.0 + occupied * 100_000.0
    }

    fun collisionCost(edge: PlacedEdge): Double {
        val blocked = edge.segments.count { segment ->
            nodeIndex.query(segment.bounds).any { segment.crosses(interior(it.bounds)) } ||
                (extras + edgeObstacles[edge.edge.id].orEmpty()).any(segment::crosses) ||
                borders.blocks(segment, edge.edge.id)
        }
        return blocked * 1_000_000_000.0 + conflicts(edge).size * 100_000.0 +
            (edge.resolvedLabelBounds?.let { labelCost(it, edge.edge.id) +
                if (it.intersects(edge.arrowPath.bounds2D)) 100_000.0 else 0.0 } ?: 0.0)
    }

    /** 网格通道不能穿过内容，优先允许交叉而非长距离平行共线。 */
    fun corridorCost(segment: RoutingSegment, edgeId: String): Double {
        if (nodeIndex.query(segment.bounds).any { segment.crosses(interior(it.bounds)) } ||
            (extras + edgeObstacles[edgeId].orEmpty()).any(segment::crosses) ||
            borders.blocks(segment, edgeId)) return Double.POSITIVE_INFINITY
        return edgeIndex.query(queryBounds(segment)).filter { it.edgeId != edgeId }.sumOf { obstacle ->
            if (obstacle.segment?.let { segment.sharedRun(it, laneGap) > 0.01 } ?: segment.crosses(obstacle.bounds))
                100_000.0 else 0.0
        }
    }

    /** 简单折线路径失败时，利用已有通道和标签边界提供替代网格通道。 */
    fun occupiedChannels(edgeId: String, horizontal: Boolean): List<Double> = reservations
        .filterKeys { it != edgeId }.values.flatten().flatMap { reservation ->
            val segment = reservation.segment
            when {
                segment == null -> if (horizontal) listOf(reservation.bounds.minY - 12, reservation.bounds.maxY + 12)
                    else listOf(reservation.bounds.minX - 12, reservation.bounds.maxX + 12)
                horizontal && abs(segment.y1 - segment.y2) < 0.01 -> listOf(segment.y1 - 12, segment.y1 + 12)
                !horizontal && abs(segment.x1 - segment.x2) < 0.01 -> listOf(segment.x1 - 12, segment.x1 + 12)
                else -> emptyList()
            }
        }.distinct()

    private fun interior(bounds: Rectangle2D): Rectangle2D = Rectangle2D.Double(
        bounds.x + 0.5, bounds.y + 0.5, max(0.0, bounds.width - 1), max(0.0, bounds.height - 1),
    )

    private fun queryBounds(segment: RoutingSegment): Rectangle2D = segment.bounds.let {
        Rectangle2D.Double(it.x - laneGap, it.y - laneGap, it.width + laneGap * 2, it.height + laneGap * 2)
    }
}
