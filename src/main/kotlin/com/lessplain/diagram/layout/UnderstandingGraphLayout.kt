package com.lessplain.diagram.layout

import com.lessplain.diagram.detail.DetailSize
import com.lessplain.diagram.geometry.LayoutDirection
import com.lessplain.diagram.geometry.UnderstandingGraphLayout
import com.lessplain.diagram.layout.cluster.ReadingClusterLayout
import com.lessplain.diagram.layout.cluster.directClusterLayout
import com.lessplain.diagram.layout.cluster.layoutFoldedGroups
import com.lessplain.diagram.layout.cluster.readingClusterPhases
import com.lessplain.diagram.routing.routeMovedEdges
import com.lessplain.model.UnderstandingGraph
import com.lessplain.model.graph.DiagramCluster
import java.awt.geom.Point2D
import java.awt.geom.Rectangle2D

internal fun completeGroups(graph: UnderstandingGraph, clusters: List<DiagramCluster>): List<DiagramCluster> {
    val covered = clusters.flatMapTo(hashSetOf()) { it.nodeIds }
    val ungrouped = graph.nodes.mapTo(linkedSetOf()) { it.id }.apply { removeAll(covered) }
    return if (ungrouped.isEmpty()) clusters else clusters + DiagramCluster("@ungrouped", "其他步骤", ungrouped)
}

/** 先按阅读阶段排列分组，再为全部关系布线。 */
internal fun layoutUnderstandingClusters(
    graph: UnderstandingGraph,
    clusters: List<DiagramCluster>,
    direction: LayoutDirection = LayoutDirection.VERTICAL,
    detail: DetailSize? = null,
    folded: Set<String> = emptySet(),
): UnderstandingGraphLayout {
    val groups = completeGroups(graph, clusters)
    val phases = readingClusterPhases(graph, groups)
    if (folded.isEmpty()) return ReadingClusterLayout.layout(graph, groups, direction, phases, detail).attachBranches(graph, detail)
    return layoutFoldedGroups(graph, groups, folded) { visible, frames, summaries ->
        ReadingClusterLayout.layout(visible, frames, direction, phases, detail, summaries).attachBranches(visible, detail)
    }
}

/** 独立图的布局入口。 */
internal fun layoutUnderstandingGraph(
    graph: UnderstandingGraph,
    direction: LayoutDirection = LayoutDirection.VERTICAL,
    detail: DetailSize? = null,
): UnderstandingGraphLayout {
    val input = DiagramLayoutInput.prepare(graph, direction, detail = detail)
    val reserved = reserveDiagramPorts(input, portCapacity(graph))
    val layout = directClusterLayout(reserved) ?: bypassLayout(reserved) ?: ElkGraphLayoutAdapter.layout(input)
    return layout.attachBranches(graph, detail)
}

/** 临时占位只参与分组排版。恢复原节点后重新布线，避开分支列并连接真实端口。 */
private fun UnderstandingGraphLayout.attachBranches(graph: UnderstandingGraph, detail: DetailSize?): UnderstandingGraphLayout {
    if (detail == null) return this
    val placed = nodes[detail.node] ?: return this
    val reserved = placed.bounds
    val root = Rectangle2D.Double(reserved.maxX - detail.rootWidth, reserved.centerY - detail.rootHeight / 2,
        detail.rootWidth, detail.rootHeight)
    // 单列流程以真实节点为中轴。若仍按占位框居中，出线会折回左侧并压住细讲。
    val group = clusters.firstOrNull { detail.node in it.nodeIds }?.nodeIds ?: nodes.keys
    val aligned = group.all { id ->
        val box = nodes.getValue(id).bounds
        box.width <= reserved.width && kotlin.math.abs(box.centerX - reserved.centerX) < 0.5
    }
    val actual = nodes.mapValues { (id, item) ->
        val box = item.bounds
        when {
            id == detail.node -> placed.copy(bounds = root)
            aligned && id in group -> {
                val x = minOf(root.centerX - box.width / 2, reserved.maxX - box.width)
                item.copy(bounds = Rectangle2D.Double(x, box.y, box.width, box.height))
            }
            else -> item
        }
    }
    // 连线也占空间，主图不得从原节点左侧穿过扇形分支。
    val branches = detail.area(root).apply { width = detail.extension - 1.0 }
    val routed = routeMovedEdges(this, actual, mainlineEdgeIds(graph), listOf(branches))
    val outer = Rectangle2D.Double().also { it.setRect(bounds) }
    routed.forEach { outer.add(it.paintBounds) }
    return copy(nodes = actual, edges = routed, bounds = outer)
}

/** 节点拖动后重新布线，保留自动布局作为整理时的恢复依据。 */
internal fun positionUnderstandingNodes(
    graph: UnderstandingGraph,
    base: UnderstandingGraphLayout,
    positions: Map<String, Point2D.Double>,
): UnderstandingGraphLayout {
    if (positions.isEmpty()) return base
    val nodes = base.nodes.mapValues { (id, placed) ->
        val point = positions[id]?.takeIf { it.x.isFinite() && it.y.isFinite() }
        if (point == null) placed else placed.copy(bounds = Rectangle2D.Double(
            point.x, point.y, placed.bounds.width, placed.bounds.height,
        ))
    }
    val frames = base.clusters.map { cluster ->
        if (positions.keys.none { it in cluster.nodeIds })
            return@map cluster
        val bounds = Rectangle2D.Double().apply { setRect(cluster.bounds) }
        cluster.nodeIds.mapNotNull(nodes::get).forEach { placed ->
            val b = placed.bounds
            bounds.add(Rectangle2D.Double(b.x - 24, b.y - 42, b.width + 48, b.height + 94))
        }
        cluster.copy(bounds = bounds)
    }
    val edges = routeMovedEdges(base.copy(clusters = frames), nodes, mainlineEdgeIds(graph))
    val clusters = frames.map { cluster ->
        if (positions.keys.none { it in cluster.nodeIds }) return@map cluster
        val bounds = Rectangle2D.Double().apply { setRect(cluster.bounds) }
        edges.filter { it.edge.from in cluster.nodeIds && it.edge.to in cluster.nodeIds }
            .forEach { edge ->
                val b = edge.path.bounds2D
                bounds.add(Rectangle2D.Double(b.x - 16, b.y - 16, b.width + 32, b.height + 32))
            }
        cluster.copy(bounds = bounds)
    }
    val bounds = Rectangle2D.Double().apply { setRect(base.bounds) }
    nodes.values.forEach { bounds.add(it.bounds) }
    edges.forEach { bounds.add(it.paintBounds) }
    clusters.forEach { bounds.add(it.bounds) }
    bounds.setRect(bounds.x - GRAPH_MARGIN, bounds.y - GRAPH_MARGIN,
        bounds.width + GRAPH_MARGIN * 2, bounds.height + GRAPH_MARGIN * 2)
    return UnderstandingGraphLayout(nodes, edges, bounds, clusters)
}
