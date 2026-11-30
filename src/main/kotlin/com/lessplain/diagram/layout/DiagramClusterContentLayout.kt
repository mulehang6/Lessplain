package com.lessplain.diagram.layout

import com.lessplain.diagram.geometry.DiagramClusterText
import com.lessplain.diagram.geometry.LayoutDirection
import com.lessplain.diagram.geometry.PlacedCluster
import com.lessplain.diagram.geometry.PlacedEdge
import com.lessplain.diagram.geometry.PlacedNode
import com.lessplain.model.DiagramCluster
import com.lessplain.model.UnderstandingGraph
import java.awt.geom.AffineTransform
import java.awt.geom.Rectangle2D
import kotlin.math.max

/** 排列分组前，组内坐标为标题和节点动作预留空间。 */
internal data class DiagramClusterContent(
    val cluster: PlacedCluster,
    val nodes: Map<String, PlacedNode>,
    val edges: List<PlacedEdge>,
) {
    fun translated(x: Double, y: Double): DiagramClusterContent = copy(
        cluster = cluster.copy(bounds = cluster.bounds.translated(x, y)),
        nodes = nodes.mapValues { (_, node) -> node.copy(bounds = node.bounds.translated(x, y)) },
        edges = edges.map { it.translated(x, y) },
    )
}

internal fun layoutClusterContent(graph: UnderstandingGraph, group: DiagramCluster,
    direction: LayoutDirection, labels: Map<String, String>): DiagramClusterContent {
    val localGraph = UnderstandingGraph(graph.nodes.filter { it.id in group.nodeIds },
        graph.edges.filter { it.from in group.nodeIds && it.to in group.nodeIds })
    val input = DiagramLayoutInput.prepare(localGraph, direction, labels = labels)
    val layout = ElkGraphLayoutAdapter.layout(reserveDiagramPorts(input, graph), separateLanes = true)
    val content = Rectangle2D.Double().apply {
        layout.nodes.values.firstOrNull()?.bounds?.let(::setRect)
        layout.nodes.values.drop(1).forEach { add(it.bounds) }
        layout.edges.forEach { add(it.paintBounds) }
    }
    val width = max(360.0, content.width + 56.0)
    val top = max(84.0, DiagramClusterText.measure(group.title, width).height + 12.0)
    val box = Rectangle2D.Double(0.0, 0.0, width, content.height + top + 52)
    val cluster = PlacedCluster(group.id, group.title, box, group.nodeIds,
        DiagramClusterText.measure(group.title, box.width))
    val offsetX = (width - content.width) / 2 - content.x
    val offsetY = top - content.y
    return DiagramClusterContent(cluster,
        layout.nodes.mapValues { (_, node) -> node.copy(bounds = node.bounds.translated(offsetX, offsetY)) },
        layout.edges.map { it.translated(offsetX, offsetY) })
}

private fun Rectangle2D.Double.translated(x: Double, y: Double): Rectangle2D.Double =
    Rectangle2D.Double(this.x + x, this.y + y, width, height)

private fun PlacedEdge.translated(x: Double, y: Double): PlacedEdge = copy(
    path = java.awt.geom.Path2D.Double(AffineTransform.getTranslateInstance(x, y).createTransformedShape(path)),
    arrowX = arrowX + x, arrowY = arrowY + y, labelX = labelX + x, labelY = labelY + y,
    labelBounds = labelBounds?.translated(x, y),
)
