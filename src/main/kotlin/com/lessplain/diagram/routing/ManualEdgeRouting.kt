package com.lessplain.diagram.routing

import com.lessplain.diagram.geometry.PlacedEdge
import com.lessplain.diagram.geometry.PlacedNode
import com.lessplain.diagram.geometry.UnderstandingGraphLayout

/** 拖动保留节点坐标，只重新布置关联或新近受阻的局部连线。 */
internal fun routeMovedEdges(
    base: UnderstandingGraphLayout,
    nodes: Map<String, PlacedNode>,
    mainlineIds: Set<String>,
    extraObstacles: List<java.awt.geom.Rectangle2D> = emptyList(),
): List<PlacedEdge> {
    val movedIds = base.edges.filter { edge ->
        nodes.getValue(edge.edge.from).bounds != base.nodes.getValue(edge.edge.from).bounds ||
            nodes.getValue(edge.edge.to).bounds != base.nodes.getValue(edge.edge.to).bounds
    }.mapTo(hashSetOf()) { it.edge.id }
    val frames = base.clusters
    val headers = clusterRoutingObstacles(frames) + extraObstacles
    if (frames.size < 2) return repairEdgeRoutes(nodes, base.edges, mainlineIds, movedIds, headers)
    return repairEdgeRoutes(
        routingNodes(nodes, frames), base.edges, mainlineIds, movedIds, headers,
        edgeObstacles = unrelatedClusterObstacles(frames, base.edges),
        laneGap = DIAGRAM_LANE_GAP, minimumSharedRun = 0.01,
        clusterBorders = clusterBorderBounds(frames, base.edges),
    )
}
