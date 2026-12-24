package com.lessplain.core.navigation

import com.lessplain.model.UnderstandingGraph
import com.lessplain.model.graph.TRAVERSABLE_RELATIONS

/** 同一来源范围内可阅读的边，按原图顺序提供正向和反向邻接。 */
internal class RouteGraph(graph: UnderstandingGraph, scopes: Map<String, String>) {
    val nodes = graph.nodes
    val nodeIds = nodes.mapTo(linkedSetOf()) { it.id }.apply {
        if (scopes.isNotEmpty()) retainAll(scopes.keys)
    }
    val edges = graph.edges.filter {
        it.relation in TRAVERSABLE_RELATIONS && it.from in nodeIds && it.to in nodeIds &&
            (scopes.isEmpty() || scopes[it.from] == scopes[it.to])
    }
    val incoming = edges.groupBy { it.to }
    val outgoing = edges.groupBy { it.from }
}
