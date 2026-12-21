package com.lessplain.diagram.layout

import com.lessplain.diagram.geometry.DiagramClusterText
import com.lessplain.diagram.geometry.DiagramTextMetrics
import com.lessplain.diagram.geometry.LayoutDirection
import com.lessplain.diagram.geometry.PlacedCluster
import com.lessplain.diagram.geometry.PlacedNode
import com.lessplain.diagram.geometry.UnderstandingGraphLayout
import com.lessplain.diagram.routing.DIAGRAM_LANE_GAP
import com.lessplain.model.DiagramCluster
import com.lessplain.model.GraphNode
import com.lessplain.model.UnderstandingGraph
import java.awt.geom.Rectangle2D

/** 排版时每个收起组只保留一个布线端点。交付画布前恢复真实边和成员 ID，方便导航按需展开。 */
internal fun layoutFoldedGroups(
    graph: UnderstandingGraph,
    groups: List<DiagramCluster>,
    folded: Set<String>,
    place: (UnderstandingGraph, List<DiagramCluster>, Map<String, Int>) -> UnderstandingGraphLayout,
): UnderstandingGraphLayout {
    val owners = mutableMapOf<String, String>()
    val summaries = mutableMapOf<String, Int>()
    val frames = groups.map { group ->
        if (group.id !in folded || group.nodeIds.isEmpty()) return@map group
        val endpoint = group.nodeIds.first()
        group.nodeIds.forEach { owners[it] = endpoint }
        summaries[group.id] = group.nodeIds.size
        group.copy(nodeIds = setOf(endpoint))
    }
    val visible = UnderstandingGraph(
        graph.nodes.filter { it.id !in owners || owners[it.id] == it.id },
        graph.edges.mapNotNull { edge ->
            val from = owners[edge.from]
            val to = owners[edge.to]
            when {
                from == null && to == null -> edge
                from == to -> null
                else -> edge.copy(from = from ?: edge.from, to = to ?: edge.to)
            }
        },
    )
    val placed = place(visible, frames, summaries)
    val realGroups = groups.associateBy { it.id }
    val realEdges = graph.edges.associateBy { it.id }
    return placed.copy(
        nodes = graph.nodes.associate { node ->
            val endpoint = owners[node.id]
            val item = placed.nodes.getValue(endpoint ?: node.id)
            // 零面积的定位点保留中心坐标，既不绘制也不参与鼠标命中。
            node.id to if (endpoint == null) item else PlacedNode(node,
                Rectangle2D.Double(item.bounds.centerX, item.bounds.centerY, 0.0, 0.0))
        },
        edges = placed.edges.map { it.copy(edge = realEdges.getValue(it.edge.id)) },
        clusters = placed.clusters.map { it.copy(nodeIds = realGroups.getValue(it.id).nodeIds) },
    )
}

/** 摘要按标题和数量测宽，密集的跨组线额外保留独立端口。 */
internal fun foldedContent(
    group: DiagramCluster, endpoint: GraphNode, count: Int, capacities: Map<String, Int>, direction: LayoutDirection,
): DiagramClusterContent {
    val metrics = DiagramTextMetrics.metrics(DiagramClusterText.titleFont)
    val title = group.title.substringAfterLast("  ›  ")
    val label = metrics.stringWidth("$title  ·  $count") + 104.0
    val ports = 56.0 + capacities.getValue(endpoint.id) * DIAGRAM_LANE_GAP * 2
    val width = maxOf(label.coerceIn(216.0, 344.0), if (direction == LayoutDirection.VERTICAL) ports else 0.0)
    val height = maxOf(56.0, metrics.height + 28.0, if (direction == LayoutDirection.HORIZONTAL) ports else 0.0)
    val box = Rectangle2D.Double(0.0, 0.0, width, height)
    val port = Rectangle2D.Double(16.0, 16.0, width - 32.0, height - 32.0)
    return DiagramClusterContent(
        PlacedCluster(group.id, group.title, box, group.nodeIds, compact = true),
        mapOf(endpoint.id to PlacedNode(endpoint, port)), emptyList(),
    )
}
