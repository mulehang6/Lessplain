package com.lessplain.diagram.routing

import com.lessplain.diagram.geometry.*
import java.awt.geom.Point2D
import java.awt.geom.Rectangle2D
import kotlin.math.abs

/** 已有安全路线作保底。末轮只换跨组边，比较穿越次数与长度，不移动任何节点或标签所指的边。 */
internal fun improveClusterRoutes(
    layout: UnderstandingGraphLayout,
    ports: Map<String, DiagramEdgePorts>,
    direction: LayoutDirection,
): List<PlacedEdge> {
    if (ports.isEmpty()) return layout.edges
    val groups = layout.clusters
    val byNode = groups.flatMap { g -> g.nodeIds.map { it to g } }.toMap()
    val scene = EdgeRoutingObstacles(layout.nodes.values, clusterRoutingObstacles(groups),
        unrelatedClusterObstacles(groups, layout.edges), DIAGRAM_LANE_GAP, 0.01, clusterBorderBounds(groups, layout.edges))
    val current = layout.edges.associateByTo(linkedMapOf()) { it.edge.id }
    layout.edges.forEach(scene::add)
    val router = LocalEdgeRouter(layout.nodes, layout.edges, emptyList())
    val order = layout.edges.filter { it.edge.id in ports }.sortedWith(
        compareByDescending<PlacedEdge> { it.segments.sumOf { s -> s.length } }.thenBy { it.edge.id })
    // 先消除长绕行，再由近处短线利用释放的通道。每次只接受严格改善的方案。
    val visited = hashSetOf<String>()
    for (item in order + order.asReversed()) {
        val id = item.edge.id
        val initial = current.getValue(id)
        if (!visited.add(id) && scene.crossingCount(initial) == 0) continue
        if (scene.collisionCost(initial) != 0.0) continue
        val source = byNode.getValue(initial.edge.from).bounds
        val target = byNode.getValue(initial.edge.to).bounds
        val start = layout.nodes.getValue(initial.edge.from).bounds
        val finish = layout.nodes.getValue(initial.edge.to).bounds
        val port = ports.getValue(id)
        scene.remove(id)
        var best = initial
        var length = best.segments.sumOf { it.length }
        var crossings = scene.crossingCount(best)
        var turns = best.turns()
        if (crossings > 0 || turns > 1) {
            val vertical = direction == LayoutDirection.VERTICAL
            val lanes = bypassLanes(source, target, vertical, groups)
            val variants = endpointPairs(port, start, finish, vertical)
            for (pair in variants) {
                val a = pair.source.point
                val b = pair.target.point
                if (abs(a.x - b.x) + abs(a.y - b.y) > length + 32) continue
                for (raw in shortcuts(pair, lanes, vertical)) {
                    if (!keepsDirection(raw)) continue
                    var estimate = 0.0
                    for (i in 1..raw.lastIndex) estimate += raw[i - 1].distance(raw[i])
                    if (estimate > length + 32 + raw.size * 4 || scene.blockedStraightRun(raw, id)) continue
                    val candidate = initial.copy(path = roundedEdgePath(raw), arrowX = b.x, arrowY = b.y,
                        arrowDx = -pair.target.side.dx.toDouble(), arrowDy = -pair.target.side.dy.toDouble(),
                        labelBounds = null)
                    val distance = candidate.segments.sumOf { it.length }
                    val bends = candidate.turns()
                    if (distance > length + 32 || !scene.clearPath(candidate)) continue
                    val count = scene.crossingCount(candidate)
                    if (count > crossings || count == crossings && distance + bends * 18 >= length + turns * 18 - 0.1) continue
                    val placed = router.placeLabel(candidate, scene, false)
                    if (placed.layoutLabel != null && scene.collisionCost(placed) > 0) continue
                    // 未常显的摘要在高亮时才绘制，也需要跟着新路径走。
                    val segment = placed.segments.maxByOrNull { it.length }
                    best = if (placed.layoutLabel == null && segment != null && !placed.edge.summary.isNullOrBlank())
                        placed.copy(labelX = (segment.x1 + segment.x2) / 2, labelY = (segment.y1 + segment.y2) / 2)
                    else placed
                    length = distance
                    crossings = count
                    turns = bends
                }
            }
        }
        scene.add(best)
        current[id] = best
    }
    return current.values.toList()
}

private fun PlacedEdge.turns() = segments.count { abs(it.x1 - it.x2) > 0.01 && abs(it.y1 - it.y2) > 0.01 } / 2

/** 同侧转出可让回调沿外侧返回。多个端口在中心两侧依次试探，独立间距仍由场景检查。 */
private fun endpointPairs(
    fixed: DiagramEdgePorts, from: Rectangle2D, to: Rectangle2D, vertical: Boolean,
): List<DiagramEdgePorts> = buildList {
    add(fixed)
    val sides = if (vertical) listOf(RoutingSide.WEST, RoutingSide.EAST) else listOf(RoutingSide.NORTH, RoutingSide.SOUTH)
    fun port(box: Rectangle2D, side: RoutingSide, offset: Double): DiagramPort {
        val center = Point2D.Double(box.centerX + side.dx * box.width / 2, box.centerY + side.dy * box.height / 2)
        if (side.dx == 0) center.x += offset else center.y += offset
        return DiagramPort(center, side)
    }
    for (offset in listOf(0.0, -DIAGRAM_LANE_GAP, DIAGRAM_LANE_GAP)) {
        for (side in sides) {
            val start = port(from, side, offset)
            val end = port(to, side, offset)
            add(DiagramEdgePorts(start, end))
            add(DiagramEdgePorts(start, port(to, side.opposite(), offset)))
            if (offset != 0.0) {
                // 同侧的平行连线要嵌套，端口次序相反才不会在两个弯道内互相穿越。
                add(DiagramEdgePorts(start, port(to, side, -offset)))
            } else {
                add(DiagramEdgePorts(start, fixed.target))
                add(DiagramEdgePorts(fixed.source, end))
            }
        }
    }
}

private fun bypassLanes(a: Rectangle2D, b: Rectangle2D, vertical: Boolean, groups: List<PlacedCluster>): List<Double> {
    fun low(box: Rectangle2D) = if (vertical) box.minX else box.minY
    fun high(box: Rectangle2D) = if (vertical) box.maxX else box.maxY
    val left = minOf(low(a), low(b))
    val right = maxOf(high(a), high(b))
    val outerLeft = groups.minOf { low(it.bounds) }
    val outerRight = groups.maxOf { high(it.bounds) }
    val gapStart = minOf(high(a), high(b))
    val gapEnd = maxOf(low(a), low(b))
    val between = if (gapEnd - gapStart >= 48.0) listOf(gapStart + 24.0, gapEnd - 24.0) else emptyList()
    return between + listOf(12.0, 24.0, 36.0, 48.0).flatMap {
        listOf(left - it, right + it, outerLeft - it, outerRight + it)
    }.distinct()
}

private fun shortcuts(pair: DiagramEdgePorts, lanes: List<Double>, vertical: Boolean) = sequence {
    val a = pair.source.point
    val b = pair.target.point
    val s = Point2D.Double(a.x + pair.source.side.dx * 18, a.y + pair.source.side.dy * 18)
    val t = Point2D.Double(b.x + pair.target.side.dx * 18, b.y + pair.target.side.dy * 18)
    fun path(first: Point2D.Double, second: Point2D.Double? = null) =
        if (second == null) listOf(a, s, first, t, b) else listOf(a, s, first, second, t, b)
    yield(path(Point2D.Double(s.x, t.y)))
    yield(path(Point2D.Double(t.x, s.y)))
    val mx = (s.x + t.x) / 2
    val my = (s.y + t.y) / 2
    yield(path(Point2D.Double(mx, s.y), Point2D.Double(mx, t.y)))
    yield(path(Point2D.Double(s.x, my), Point2D.Double(t.x, my)))
    for (v in lanes) {
        if (vertical) yield(path(Point2D.Double(v, s.y), Point2D.Double(v, t.y)))
        else yield(path(Point2D.Double(s.x, v), Point2D.Double(t.x, v)))
    }
}

private fun keepsDirection(points: List<Point2D.Double>): Boolean {
    var dx = 0.0
    var dy = 0.0
    for (i in 1..points.lastIndex) {
        val x = points[i].x - points[i - 1].x
        val y = points[i].y - points[i - 1].y
        if (abs(x) + abs(y) < 0.01) continue
        if (dx * x + dy * y < 0) return false
        dx = x
        dy = y
    }
    return true
}
