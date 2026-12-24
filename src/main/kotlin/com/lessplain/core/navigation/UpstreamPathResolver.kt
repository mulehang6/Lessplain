package com.lessplain.core.navigation

import com.lessplain.model.UnderstandingGraph

/** 计算入口到目标路线的有限并集，首次到达目标即停止。 */
internal class UpstreamPathResolver(private val graph: RouteGraph) {
    constructor(graph: UnderstandingGraph, scopes: Map<String, String> = emptyMap()) : this(RouteGraph(graph, scopes))

    private val nodeIds = graph.nodeIds
    private val edges = graph.edges
    private val outgoing = graph.outgoing
    private val incoming = graph.incoming
    // 沿长链连续阅读时，保存每个前缀会占用平方级空间。
    private val cache = object : LinkedHashMap<String, Set<String>>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Set<String>>?) = size > 8
    }

    fun edgeIdsTo(target: String): Set<String> = cache.getOrPut(target) {
        if (target !in nodeIds) return@getOrPut emptySet()
        val ancestors = reach(listOf(target)) { node ->
            incoming[node].orEmpty().filter { it.from != target }.map { it.from }
        }
        if (ancestors.size == 1) return@getOrPut emptySet()
        val starts = graph.nodes.filter { it.id in ancestors && "start" in it.flowRoles }.map { it.id }
        val roots = starts.ifEmpty { sourceComponents(ancestors) }
        val reachable = reach(roots) { node ->
            if (node == target) emptyList() else outgoing[node].orEmpty().map { it.to }
        }
        edges.filter { it.from != target && it.from in reachable && it.to in ancestors }
            .mapTo(linkedSetOf()) { it.id }
    }

    /** 迭代式 Kosaraju 保留封闭上游分量的可读性，不随意选择入口。 */
    private fun sourceComponents(ancestors: Set<String>): List<String> {
        val visited = hashSetOf<String>()
        val finished = mutableListOf<String>()
        for (start in ancestors) {
            val stack = ArrayDeque<Pair<String, Boolean>>()
            stack.addLast(start to false)
            while (stack.isNotEmpty()) {
                val (node, exit) = stack.removeLast()
                if (exit) {
                    finished += node
                } else if (visited.add(node)) {
                    stack.addLast(node to true)
                    outgoing[node].orEmpty().forEach { edge ->
                        if (edge.to in ancestors && edge.to !in visited) stack.addLast(edge.to to false)
                    }
                }
            }
        }
        val componentOf = mutableMapOf<String, Int>()
        val components = mutableListOf<MutableList<String>>()
        for (start in finished.asReversed()) {
            if (start in componentOf) continue
            val index = components.size
            val members = mutableListOf<String>()
            components += members
            val stack = ArrayDeque<String>()
            stack.addLast(start)
            componentOf[start] = index
            while (stack.isNotEmpty()) {
                val node = stack.removeLast()
                members += node
                incoming[node].orEmpty().forEach { edge ->
                    if (edge.from in ancestors && edge.from !in componentOf) {
                        componentOf[edge.from] = index
                        stack.addLast(edge.from)
                    }
                }
            }
        }
        val hasIncoming = hashSetOf<Int>()
        edges.filter { it.from in ancestors && it.to in ancestors }.forEach { edge ->
            if (componentOf[edge.from] != componentOf[edge.to]) hasIncoming += componentOf.getValue(edge.to)
        }
        return components.filterIndexed { index, _ -> index !in hasIncoming }.flatten()
    }

    private fun reach(starts: List<String>, adjacent: (String) -> List<String>): Set<String> {
        val visited = linkedSetOf<String>()
        val pending = ArrayDeque<String>()
        starts.forEach { if (visited.add(it)) pending.addLast(it) }
        while (pending.isNotEmpty()) {
            adjacent(pending.removeFirst()).forEach { if (visited.add(it)) pending.addLast(it) }
        }
        return visited
    }
}
