package com.lessplain.diagram.geometry

import com.lessplain.model.GraphEdge
import com.lessplain.model.UnderstandingGraph

/** 分叉和汇合处预留文字空间。临时高亮只改变绘制，不会重新跑布局。 */
internal fun structuralEdgeLabels(graph: UnderstandingGraph): Map<String, String> {
    val outgoing = graph.edges.groupingBy { it.from }.eachCount()
    val incoming = graph.edges.groupingBy { it.to }.eachCount()
    return graph.edges.mapNotNull { edge ->
        val branch = outgoing.getValue(edge.from) >= 2 || incoming.getValue(edge.to) >= 2
        visibleEdgeLabel(edge, branch)?.let { edge.id to it }
    }.toMap()
}

internal fun visibleEdgeLabel(edge: GraphEdge, branchOrHighlighted: Boolean): String? {
    val condition = edge.condition?.trim()?.takeIf(String::isNotEmpty)
    if (condition != null) return condition.take(32)
    if (!branchOrHighlighted) return null
    val summary = edge.summary?.trim()?.takeIf(String::isNotEmpty) ?: return null
    val length = summary.codePointCount(0, summary.length)
    return if (length <= 16) summary else summary.substring(0, summary.offsetByCodePoints(0, 15)) + "…"
}
