package com.lessplain.diagram.layout.cluster

import com.lessplain.diagram.geometry.PlacedNode
import com.lessplain.diagram.geometry.UnderstandingGraphLayout
import com.lessplain.diagram.layout.DiagramLayoutInput
import com.lessplain.diagram.layout.graphBounds
import com.lessplain.diagram.layout.mainlineEdgeIds
import com.lessplain.diagram.routing.DIAGRAM_LANE_GAP
import com.lessplain.diagram.routing.allocateClusterPorts
import com.lessplain.diagram.routing.clusterRouteDefects
import com.lessplain.diagram.routing.repairEdgeRoutes
import java.awt.geom.Rectangle2D

/**
 * 有序的小型多级分叉按最长前驱深度分层，复用组间的端口分配和避障。
 * 只接受窄层、单入口、有限跨层连线；几何有冲突就让 ELK 重新求解。
 */
internal fun rankedClusterLayout(input: DiagramLayoutInput): UnderstandingGraphLayout? {
    val graph = input.graph
    if (graph.nodes.size !in 4..16 || graph.nodes.any { it.kind == "question" }) return null
    val incoming = graph.edges.groupBy { it.to }
    val depths = mutableMapOf<String, Int>()
    for (node in graph.nodes) {
        val edges = incoming[node.id].orEmpty()
        if (edges.isEmpty() && depths.isNotEmpty()) return null
        val parent = edges.maxOfOrNull { depths[it.from] ?: return null } ?: -1
        depths[node.id] = parent + 1
    }
    val layers = graph.nodes.groupBy { depths.getValue(it.id) }.toSortedMap()
    if (layers.values.any { it.size > 3 } || layers.values.none { it.size > 1 }) return null
    if (graph.edges.any { depths.getValue(it.to) - depths.getValue(it.from) > 2 }) return null

    val axes = BranchAxes(input)
    val nodes = linkedMapOf<String, PlacedNode>()
    var offset = 0.0
    for ((level, layer) in layers) {
        val labels = layer.flatMap { incoming[it.id].orEmpty() }
        if (level > 0) offset += 88.0 + labels.maxOf(axes::labelLength)
        val stride = maxOf(layer.maxOf { axes.depth(it.id) }, labels.maxOfOrNull(axes::labelDepth) ?: 0.0) + 60.0
        for ((i, node) in layer.withIndex()) {
            val (width, height) = input.nodeSizes.getValue(node.id)
            val cross = (i - layer.lastIndex / 2.0) * stride - axes.depth(node.id) / 2
            val start = axes.point(offset, cross)
            nodes[node.id] = PlacedNode(node, Rectangle2D.Double(start.x, start.y, width, height), input.nodeFont)
        }
        offset += layer.maxOf { axes.length(it.id) }
    }
    val ports = allocateClusterPorts(nodes, emptyList(), graph.edges, input.direction)
    val initial = graph.edges.map { edge ->
        initialClusterEdge(edge, ports.getValue(edge.id)).copy(
            reserveSummary = edge.condition.isNullOrBlank() && edge.id in input.edgeLabels)
    }
    val edges = repairEdgeRoutes(nodes, initial, mainlineEdgeIds(graph), movedEdgeIds = ports.keys,
        laneGap = DIAGRAM_LANE_GAP, minimumSharedRun = 0.01, fixedPorts = ports)
    val result = UnderstandingGraphLayout(nodes, edges, graphBounds(nodes.values, edges))
    return result.takeIf { clusterRouteDefects(it) == 0 && it.crossings.size <= 2 }
}
