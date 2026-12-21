package com.lessplain.diagram.layout

import com.lessplain.diagram.geometry.LayoutDirection
import com.lessplain.diagram.geometry.PlacedEdge
import com.lessplain.diagram.geometry.UnderstandingGraphLayout
import com.lessplain.diagram.geometry.roundedEdgePath
import com.lessplain.diagram.routing.DIAGRAM_LANE_GAP
import com.lessplain.model.GraphEdge
import java.awt.geom.Point2D

/**
 * 有序主链带向前跳转时，直接沿主链两侧分配通道。每侧只用一个入端口和一个出端口，
 * 不让跳线穿过主链的条件标签。回边、并行主边、带标签的跳线和高扇出图交给 ELK。
 */
internal fun bypassLayout(input: DiagramLayoutInput): UnderstandingGraphLayout? {
    val graph = input.graph
    if (graph.edges.size < graph.nodes.size || graph.nodes.size < 3) return null
    val order = graph.nodes.mapIndexed { i, node -> node.id to i }.toMap()
    if (order.size != graph.nodes.size) return null
    val steps = arrayOfNulls<GraphEdge>(graph.nodes.size - 1)
    val bypasses = mutableMapOf<Int, MutableList<GraphEdge>>()
    for (edge in graph.edges) {
        val start = order[edge.from] ?: return null
        val end = order[edge.to] ?: return null
        if (end <= start) return null
        if (end == start + 1) {
            if (steps[start] != null) return null
            steps[start] = edge
        } else {
            if (edge.id in input.edgeLabels) return null
            val row = bypasses.getOrPut(start) { mutableListOf() }
            if (row.size >= 2) return null
            row.add(edge)
        }
    }
    if (steps.any { it == null }) return null
    val chain = chainLayout(input.copy(graph = graph.copy(edges = steps.requireNoNulls().asList()))) ?: return null
    val vertical = input.direction == LayoutDirection.VERTICAL
    fun point(u: Double, v: Double) = if (vertical) Point2D.Double(v, u) else Point2D.Double(u, v)
    val laneEnds = Array(2) { IntArray(8) }
    val incoming = Array(2) { BooleanArray(graph.nodes.size) }
    val routes = chain.edges.associateByTo(hashMapOf()) { it.edge.id }
    val inset = 2 * DIAGRAM_LANE_GAP
    for (start in steps.indices) {
        val jumps = bypasses[start] ?: continue
        // 同一侧通道到达目标后即可复用。优先靠内，避免单条跳线把画布拉宽。
        var occupied = -1
        for (edge in jumps.sortedBy { order.getValue(it.to) }) {
            val end = order.getValue(edge.to)
            val side = (0..1).filter { it != occupied && !incoming[it][end] }
                .minByOrNull { i -> laneEnds[i].count { it > start } } ?: return null
            val lane = laneEnds[side].indexOfFirst { it <= start }
            if (lane < 0) return null
            occupied = side
            incoming[side][end] = true
            laneEnds[side][lane] = end
            val sign = if (side == 0) 1 else -1
            val border = if (vertical) {
                if (side == 0) chain.bounds.maxX - GRAPH_MARGIN else chain.bounds.minX + GRAPH_MARGIN
            } else {
                if (side == 0) chain.bounds.maxY - GRAPH_MARGIN else chain.bounds.minY + GRAPH_MARGIN
            }
            val track = border + sign * (inset + lane * 1.5 * DIAGRAM_LANE_GAP)
            val a = chain.nodes.getValue(edge.from).bounds
            val b = chain.nodes.getValue(edge.to).bounds
            val u = if (vertical) a.maxY else a.maxX
            val v = if (vertical) b.minY else b.minX
            val port = (if (vertical) a.centerX else a.centerY) + sign * inset
            val target = point(v, port)
            val path = roundedEdgePath(listOf(point(u, port), point(u + inset, port),
                point(u + inset, track), point(v - inset, track), point(v - inset, port), target))
            val arrow = point(1.0, 0.0)
            val mid = point((u + v) / 2, track)
            routes[edge.id] = PlacedEdge(edge, path, target.x, target.y, arrow.x, arrow.y, mid.x, mid.y)
        }
    }
    if (routes.size != graph.edges.size) return null
    val edges = graph.edges.map { routes.getValue(it.id) }
    return UnderstandingGraphLayout(chain.nodes, edges, graphBounds(chain.nodes.values, edges))
}
