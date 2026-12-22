package com.lessplain.diagram.routing

import com.lessplain.diagram.geometry.DiagramTextMetrics
import com.lessplain.diagram.geometry.PlacedEdge
import com.lessplain.diagram.geometry.PlacedNode
import com.lessplain.diagram.geometry.roundedEdgePath
import java.awt.geom.Point2D
import java.awt.geom.Rectangle2D
import kotlin.math.abs
import kotlin.math.min

/** 在现有空闲通道中修复连线，不移动节点，也不替换 ELK 布局。 */
internal class LocalEdgeRouter(
    private val nodes: Map<String, PlacedNode>,
    orderedEdges: List<PlacedEdge>,
    private val extras: List<Rectangle2D>,
    private val edgeObstacles: Map<String, List<Rectangle2D>> = emptyMap(),
    private val fixedPorts: Map<String, DiagramEdgePorts> = emptyMap(),
) {
    private val outgoing = orderedEdges.groupBy { it.edge.from }
    private val incoming = orderedEdges.groupBy { it.edge.to }

    fun route(original: PlacedEdge, obstacles: EdgeRoutingObstacles, moved: Boolean): PlacedEdge {
        if (!moved) {
            val placed = placeLabel(original, obstacles, preservePosition = true)
            if (obstacles.collisionCost(placed) == 0.0) return placed
        }
        // 通常几条候选内就能找到无碰撞的路径。只有全部受阻时，才比较遮挡代价。
        var best = original
        var bestCost = Double.POSITIVE_INFINITY
        fun consider(points: List<Point2D.Double>, fallback: Boolean, endsChecked: Boolean = false): PlacedEdge? {
            if (!fallback && obstacles.blockedStraightRun(points, original.edge.id, endsChecked)) return null
            val target = points.last()
            val previous = points.last { it.distanceSq(target) > 0.0001 }
            val raw = original.copy(path = roundedEdgePath(points), arrowX = target.x, arrowY = target.y,
                arrowDx = target.x - previous.x, arrowDy = target.y - previous.y, labelBounds = null)
            if (!fallback && !obstacles.clearPath(raw)) return null
            val candidate = placeLabel(raw, obstacles, preservePosition = false)
            if (!fallback) {
                val label = candidate.resolvedLabelBounds ?: return candidate
                return candidate.takeIf { obstacles.labelCost(label, original.edge.id) == 0.0 &&
                    !label.intersects(candidate.arrowPath.bounds2D) }
            }
            val score = obstacles.collisionCost(candidate) + lengthCost(candidate)
            if (score < bestCost) {
                best = candidate
                bestCost = score
            }
            return null
        }
        val lanes = Lanes(original, obstacles)
        val pairs = sidePairs(original)
        val fixed = original.edge.id in fixedPorts
        val variants = listOf(0.0, 12.0, -12.0, 24.0, -24.0)
        val corridors = if (fixed) listOf(0.0, 12.0, 24.0) else variants
        for (fallback in listOf(false, true)) {
            if (fallback && !moved) {
                best = placeLabel(original, obstacles, preservePosition = true)
                bestCost = obstacles.collisionCost(best) + lengthCost(best)
            }
            for ((sourceSide, targetSide) in pairs) {
                for (variant in variants) {
                    for (points in candidates(original, variant, sourceSide, targetSide, lanes, checkEnds = !fallback)) {
                        consider(points, fallback, endsChecked = true)?.let { return it }
                    }
                }
            }
            if (!fixed && edgeObstacles[original.edge.id].isNullOrEmpty()) continue
            for ((sourceSide, targetSide) in pairs) {
                for (variant in corridors) {
                    val shell = candidates(original, variant, sourceSide, targetSide, lanes).first()
                    val corridor = routeOrthogonalCorridor(shell[1], shell[shell.lastIndex - 1],
                        original.edge.id, lanes.boxes, obstacles, lanes::occupied) ?: continue
                    consider(listOf(shell.first()) + corridor + shell.last(), fallback)?.let { return it }
                }
            }
        }
        return best
    }

    private fun lengthCost(edge: PlacedEdge): Double = edge.segments.sumOf { it.length } + edge.segments.size * 8

    private fun sidePairs(edge: PlacedEdge): List<Pair<RoutingSide, RoutingSide>> {
        fixedPorts[edge.edge.id]?.let { return listOf(it.source.side to it.target.side) }
        val source = nodes.getValue(edge.edge.from).bounds
        val target = nodes.getValue(edge.edge.to).bounds
        val self = edge.edge.from == edge.edge.to
        val primary = if (self) RoutingSide.EAST else if (abs(target.centerY - source.centerY) >=
            abs(target.centerX - source.centerX)) {
            if (target.centerY >= source.centerY) RoutingSide.SOUTH else RoutingSide.NORTH
        } else if (target.centerX >= source.centerX) RoutingSide.EAST else RoutingSide.WEST
        val targetSide = if (self) RoutingSide.NORTH else primary.opposite()
        val sources = listOf(primary) + RoutingSide.entries.filter { it != primary }
        val targets = listOf(targetSide) + RoutingSide.entries.filter { it != targetSide }
        return sources.flatMap { from -> targets.filter { !self || it != from }.map { from to it } }
    }

    private fun port(bounds: Rectangle2D, side: RoutingSide, group: List<PlacedEdge>, edge: PlacedEdge,
        variant: Double): Point2D.Double {
        val offset = portOffset(group, edge, if (side.dx == 0) bounds.width else bounds.height, variant)
        return if (side.dx == 0) Point2D.Double(bounds.centerX + offset, if (side.dy < 0) bounds.minY else bounds.maxY)
        else Point2D.Double(if (side.dx < 0) bounds.minX else bounds.maxX, bounds.centerY + offset)
    }

    private fun candidates(edge: PlacedEdge, variant: Double, sourceSide: RoutingSide,
        targetSide: RoutingSide, lanes: Lanes, checkEnds: Boolean = false): Sequence<List<Point2D.Double>> = sequence {
        val source = nodes.getValue(edge.edge.from).bounds
        val target = nodes.getValue(edge.edge.to).bounds
        val self = edge.edge.from == edge.edge.to
        val vertical = sourceSide.dx == 0
        val fixed = fixedPorts[edge.edge.id]
        val first = fixed?.source?.point ?: port(source, sourceSide, outgoing.getValue(edge.edge.from), edge, variant)
        val last = fixed?.target?.point ?: port(target, targetSide, incoming.getValue(edge.edge.to), edge, variant)
        // 独立的出发和到达通道可能需要在距离共享节点不同的位置转弯。
        val stub = (if (self) 24 else 18) + abs(variant)
        val start = Point2D.Double(first.x + sourceSide.dx * stub, first.y + sourceSide.dy * stub)
        val end = Point2D.Double(last.x + targetSide.dx * stub, last.y + targetSide.dy * stub)
        // 同一组候选共享首尾直段，每组检查一次。末轮允许付出冲突代价，不能提前剔除。
        if (checkEnds && (lanes.obstacles.blockedRun(first, start, edge.edge.id) ||
            lanes.obstacles.blockedRun(end, last, edge.edge.id))) return@sequence
        fun path(a: Point2D.Double, b: Point2D.Double? = null) =
            if (b == null) listOf(first, start, a, end, last) else listOf(first, start, a, b, end, last)
        // 固定端口的正负偏移有相同的转弯点，仅中间的候选通道不同。
        val mirrored = fixed != null && variant < 0.0
        if (!mirrored) {
            yield(path(Point2D.Double(start.x, end.y)))
            yield(path(Point2D.Double(end.x, start.y)))
        }
        for (pass in 0..1) {
            val horizontal = (vertical && !self) == (pass == 0)
            val a = if (horizontal) start.y else start.x
            val b = if (horizontal) end.y else end.x
            fun via(v: Double) = if (horizontal) path(Point2D.Double(start.x, v), Point2D.Double(end.x, v))
                else path(Point2D.Double(v, start.y), Point2D.Double(v, end.y))
            // 零偏移时中点总在首位。直达时无需收集并排序整张图的障碍边界。
            val mid = (a + b) / 2
            if (variant == 0.0) yield(via(mid))
            val tried = if (mirrored) lanes.nearest(horizontal, a, b, -variant) else emptyList()
            for (v in lanes.nearest(horizontal, a, b, variant)) {
                if ((variant != 0.0 || v != mid) && v !in tried) yield(via(v))
            }
        }
    }

    /** 一条边的全部端口方案共用障碍边界。只比较中点两侧最近的通道与最外侧保底通道。 */
    private inner class Lanes(val edge: PlacedEdge, val obstacles: EdgeRoutingObstacles) {
        private val horizontal by lazy(LazyThreadSafetyMode.NONE) { collect(true) }
        private val vertical by lazy(LazyThreadSafetyMode.NONE) { collect(false) }

        // 同一条边的候选和 A* 使用同一份障碍。在这条边选定前，场景不会改变。
        val boxes by lazy(LazyThreadSafetyMode.NONE) {
            nodes.values.map { it.bounds } + extras + edgeObstacles[edge.edge.id].orEmpty() +
                obstacles.clusterBounds(edge.edge.id)
        }
        private val rows by lazy(LazyThreadSafetyMode.NONE) { obstacles.occupiedChannels(edge.edge.id, true) }
        private val columns by lazy(LazyThreadSafetyMode.NONE) { obstacles.occupiedChannels(edge.edge.id, false) }
        fun occupied(horizontal: Boolean) = if (horizontal) rows else columns

        private fun collect(horizontal: Boolean): DoubleArray {
            val taken = occupied(horizontal)
            val channels = RoutingChannels(taken.size + 2 * (boxes.size + edge.segments.size))
            for (box in boxes) {
                channels.add((if (horizontal) box.minY else box.minX) - 24)
                channels.add((if (horizontal) box.maxY else box.maxX) + 24)
            }
            for (v in taken) channels.add(v)
            for (line in edge.segments) {
                val v = if (horizontal) line.y1 else line.x1
                channels.add(v - 12)
                channels.add(v + 12)
            }
            return channels.sorted()
        }

        fun nearest(across: Boolean, a: Double, b: Double, variant: Double): List<Double> {
            val base = if (across) horizontal else vertical
            val mid = (a + b) / 2
            val right = base.binarySearch(mid).let { if (it < 0) -it - 1 else it }
            // 有序通道自中点向两侧归并，局部候选与常规通道使用相同的距离和坐标顺序。
            val local = doubleArrayOf(mid + variant, a - 24, a + 24, b - 24, b + 24)
            local.sort()
            var left = right - 1
            var next = right
            var extra = local.binarySearch(mid).let { if (it < 0) -it - 1 else it }
            var before = extra - 1
            val result = ArrayList<Double>(26)
            fun append(value: Double) {
                if (result.isEmpty() || result.last() != value) result.add(value)
            }
            while (result.size < 24) {
                val low = maxOf(if (left >= 0) base[left] else Double.NEGATIVE_INFINITY,
                    if (before >= 0) local[before] else Double.NEGATIVE_INFINITY)
                val high = minOf(if (next < base.size) base[next] else Double.POSITIVE_INFINITY,
                    if (extra < local.size) local[extra] else Double.POSITIVE_INFINITY)
                val value = if (mid - low <= high - mid) low else high
                if (!value.isFinite()) break
                append(value)
                if (left >= 0 && base[left] == value) left--
                if (before >= 0 && local[before] == value) before--
                if (next < base.size && base[next] == value) next++
                if (extra < local.size && local[extra] == value) extra++
            }
            val min = minOf(base.first(), local.first())
            val max = maxOf(base.last(), local.last())
            if (min !in result) result.add(min)
            if (max !in result) result.add(max)
            return result
        }
    }

    private fun portOffset(group: List<PlacedEdge>, edge: PlacedEdge, length: Double, variant: Double): Double {
        val index = group.indexOfFirst { it.edge.id == edge.edge.id }
        val slot = if (index == 0) 0 else (index + 1) / 2 * if (index % 2 == 1) 1 else -1
        val limit = (length / 2 - 12).coerceAtLeast(0.0)
        val step = min(12.0, limit / ((group.size + 1) / 2).coerceAtLeast(1))
        return (slot * step + variant).coerceIn(-limit, limit)
    }

    private val sizes = hashMapOf<String, Pair<Double, Double>>()

    /** 保留同分时的位置优先级。第一处零代价位置已最优，无需继续测量其余位置。 */
    internal fun placeLabel(edge: PlacedEdge, obstacles: EdgeRoutingObstacles, preservePosition: Boolean): PlacedEdge {
        val text = edge.layoutLabel ?: return edge
        val (width, height) = sizes.getOrPut(text) { DiagramTextMetrics.edgeLabelSize(text) }
        val arrow = edge.arrowPath.bounds2D
        var best: Rectangle2D.Double? = null
        var cost = Double.POSITIVE_INFINITY
        fun check(x: Double, y: Double): Boolean {
            val bounds = Rectangle2D.Double(x - width / 2, y - height / 2, width, height)
            val next = obstacles.labelCost(bounds, edge.edge.id) +
                if (bounds.intersects(arrow)) 100_000.0 else 0.0
            if (next < cost) {
                cost = next
                best = bounds
            }
            return cost == 0.0
        }
        if (preservePosition) edge.resolvedLabelBounds?.let { if (check(it.centerX, it.centerY)) return edge }
        segments@ for (segment in edge.segments.sortedByDescending { it.length }.take(12)) {
            for (fraction in FRACTIONS) {
                val x = segment.x1 + (segment.x2 - segment.x1) * fraction
                val y = segment.y1 + (segment.y2 - segment.y1) * fraction
                if (check(x, y)) break@segments
                if (abs(segment.y1 - segment.y2) < 0.01) {
                    if (check(x, y - height / 2 - 6) || check(x, y + height / 2 + 6)) break@segments
                } else if (check(x - width / 2 - 6, y) || check(x + width / 2 + 6, y)) break@segments
            }
        }
        val bounds = best ?: return edge
        return edge.copy(labelX = bounds.centerX, labelY = bounds.centerY, labelBounds = bounds)
    }

    private companion object {
        val FRACTIONS = doubleArrayOf(0.5, 0.25, 0.75)
    }
}
