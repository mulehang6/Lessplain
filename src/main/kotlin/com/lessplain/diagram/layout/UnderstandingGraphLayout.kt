package com.lessplain.diagram.layout

import com.lessplain.diagram.geometry.LayoutDirection
import com.lessplain.diagram.geometry.UnderstandingGraphLayout
import com.lessplain.diagram.routing.routeMovedEdges
import com.lessplain.model.DiagramCluster
import com.lessplain.model.UnderstandingGraph
import java.awt.geom.Point2D
import java.awt.geom.Rectangle2D

/** 先按阅读阶段排列分组，再为全部关系布线。 */
internal fun layoutUnderstandingClusters(
    graph: UnderstandingGraph,
    clusters: List<DiagramCluster>,
    direction: LayoutDirection = LayoutDirection.VERTICAL,
    lesson: com.lessplain.diagram.lesson.LessonSize? = null,
): UnderstandingGraphLayout = ReadingClusterLayout.layout(graph, clusters, direction, lesson)

/** 独立图的布局入口。 */
internal fun layoutUnderstandingGraph(
    graph: UnderstandingGraph,
    direction: LayoutDirection = LayoutDirection.VERTICAL,
    lesson: com.lessplain.diagram.lesson.LessonSize? = null,
): UnderstandingGraphLayout {
    val input = DiagramLayoutInput.prepare(graph, direction, lesson = lesson)
    return directClusterLayout(reserveDiagramPorts(input, portCapacity(graph))) ?: ElkGraphLayoutAdapter.layout(input)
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
    bounds.setRect(bounds.x - MARGIN, bounds.y - MARGIN,
        bounds.width + MARGIN * 2, bounds.height + MARGIN * 2)
    return UnderstandingGraphLayout(nodes, edges, bounds, clusters)
}

private const val MARGIN = 95.0
