package com.lessplain.core.navigation

import com.lessplain.model.GraphEdge
import com.lessplain.model.UnderstandingGraph

/** 在来源记录内计算入口到目标的高亮范围，不枚举路线。 */
class UpstreamRoutes internal constructor(graph: RouteGraph) {
    constructor(graph: UnderstandingGraph, scopes: Map<String, String> = emptyMap()) : this(RouteGraph(graph, scopes))

    private val nodeIds = graph.nodeIds
    private val edges = graph.edges
    private val outgoing = graph.outgoing
    private val incoming = graph.incoming
    val entryNodeIds: List<String> = nodeIds.filter { incoming[it].isNullOrEmpty() }.sorted()
    private val reachableFromEntries = reachable(entryNodeIds) { outgoing[it].orEmpty().map(GraphEdge::to) }

    /** 所有符合条件的边只高亮一次，不设置候选数量或分页限制。 */
    fun edgesTo(targetNodeId: String): Set<String> {
        if (targetNodeId !in nodeIds) return emptySet()
        val ancestors = ancestorsOf(targetNodeId)
        return edges.asSequence()
            .filter { it.from in reachableFromEntries && it.to in ancestors }
            .map { it.id }
            .toSet()
    }

    private fun ancestorsOf(nodeId: String): Set<String> =
        reachable(listOf(nodeId)) { incoming[it].orEmpty().map(GraphEdge::from) }

    private fun reachable(starts: List<String>, successors: (String) -> List<String>): Set<String> {
        val result = starts.toMutableSet()
        val pending = ArrayDeque(starts)
        while (pending.isNotEmpty()) {
            for (next in successors(pending.removeFirst())) if (result.add(next)) pending.addLast(next)
        }
        return result
    }
}
