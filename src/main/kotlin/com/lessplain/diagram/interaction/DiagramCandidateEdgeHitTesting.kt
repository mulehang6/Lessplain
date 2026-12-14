package com.lessplain.diagram.interaction

import com.lessplain.diagram.UnderstandingDiagram
import com.lessplain.diagram.controls.edgeRelationship
import com.lessplain.diagram.controls.edgeTooltip
import com.lessplain.diagram.geometry.PlacedEdge
import java.awt.Point
import java.awt.geom.Line2D
import java.awt.geom.Point2D

/** 优先命中标签，共用连线段不能替用户猜测平行候选。 */
internal fun candidateEdgeAt(edges: List<PlacedEdge>, ids: Set<String>?, point: Point2D, tolerance: Double): String? {
    var label: String? = null
    var nearest: String? = null
    var best = Double.POSITIVE_INFINITY
    var second = Double.POSITIVE_INFINITY
    for (edge in edges) {
        val id = edge.edge.id
        if (ids != null && id !in ids) continue
        if (edge.resolvedLabelBounds?.contains(point) == true) {
            if (label != null) return null
            label = id
        }
        if (label != null) continue
        val bounds = edge.paintBounds
        if (point.x < bounds.minX - tolerance || point.x > bounds.maxX + tolerance ||
            point.y < bounds.minY - tolerance || point.y > bounds.maxY + tolerance) continue
        val distance = edge.segments.minOfOrNull {
            Line2D.ptSegDist(it.x1, it.y1, it.x2, it.y2, point.x, point.y)
        } ?: continue
        if (distance > tolerance) continue
        if (distance < best) {
            second = best
            best = distance
            nearest = id
        } else if (distance < second) second = distance
    }
    return label ?: nearest?.takeIf { second - best >= 0.001 }
}

internal fun UnderstandingDiagram.candidateEdgeAt(point: Point): String? {
    if (nodeAt(point) != null) return null
    return candidateEdgeAt(layout.edges, routeNavigation?.clickableEdgeIds ?: routeChoice.edgeIds,
        screenToWorld(point), 6.0 / zoom)
}

/** 普通边与分支候选共用几何消歧，但不扩大左键选路范围。 */
internal fun UnderstandingDiagram.edgeAt(point: Point): com.lessplain.model.GraphEdge? {
    if (nodeAt(point) != null || clusterEditAt(point) != null) return null
    val id = candidateEdgeAt(layout.edges, null,
        screenToWorld(point), 6.0 / zoom) ?: return null
    return layout.edgesById[id]?.edge
}

internal fun UnderstandingDiagram.edgeTooltipAt(point: Point): String? = edgeAt(point)?.let {
    val link = layout.connections[it.id]
    val edge = if (link == null) it else it.copy(summary = listOfNotNull(
        "${link.from.title} → ${link.to.title}", edgeRelationship(it, record.graph), it.summary,
    ).joinToString(" · "))
    edgeTooltip(edge, record.graph, getFontMetrics(javax.swing.UIManager.getFont("ToolTip.font") ?: font))
}
