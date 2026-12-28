package com.lessplain.diagram.geometry

import com.lessplain.model.GraphEdge
import com.lessplain.model.GraphNode
import java.awt.geom.Path2D
import java.awt.geom.Rectangle2D

internal enum class LayoutDirection { VERTICAL, HORIZONTAL }

/** 节点携带布局时的字体快照，测量和绘制必须使用同一字体。 */
internal data class PlacedNode(
    val node: GraphNode,
    val bounds: Rectangle2D.Double,
    val font: java.awt.Font? = null,
    val reveal: Double = 1.0,
)

internal data class PlacedEdge(
    val edge: GraphEdge,
    val path: Path2D.Double,
    val arrowX: Double,
    val arrowY: Double,
    val arrowDx: Double,
    val arrowDy: Double,
    val labelX: Double,
    val labelY: Double,
    val labelBounds: Rectangle2D.Double? = null,
    val reserveSummary: Boolean = false,
) {
    val layoutLabel: String? by lazy { visibleEdgeLabel(edge, reserveSummary) }
    val arrowPath: Path2D.Double by lazy { edgeArrowPath(this) }
    val resolvedLabelBounds: Rectangle2D.Double? by lazy { edgeLabelBounds(this) }
    val highlightedLabelBounds by lazy { resolvedLabelBounds ?: edgeLabelBounds(this, visibleEdgeLabel(edge, true)) }
    val paintBounds: Rectangle2D.Double by lazy { edgePaintBounds(this) }
    val segments: List<RoutingSegment> by lazy { routingSegments(this) }
}

internal data class UnderstandingGraphLayout(
    val nodes: Map<String, PlacedNode>,
    val edges: List<PlacedEdge>,
    val bounds: Rectangle2D.Double,
    val clusters: List<PlacedCluster> = emptyList(),
) {
    val changeList by lazy {
        nodes.isNotEmpty() && clusters.isEmpty() && edges.isEmpty() && nodes.values.all { it.node.change != null }
    }
    val edgesById by lazy { edges.associateBy { it.edge.id } }
    val connections by lazy { groupConnections(this) }
    val crossings: List<DiagramCrossing> by lazy { diagramCrossings(edges) }
}

internal data class PlacedCluster(
    val id: String,
    val title: String,
    val bounds: Rectangle2D.Double,
    val nodeIds: Set<String> = emptySet(),
    val textLayout: ClusterTextLayout = DiagramClusterText.measure(title, bounds.width),
    val compact: Boolean = false,
    /** 目录或文件只含一个节点时，组框本身就是跨组连线的端点。 */
    val frameEndpoint: Boolean = false,
)
