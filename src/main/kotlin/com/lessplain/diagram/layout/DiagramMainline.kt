package com.lessplain.diagram.layout

import com.lessplain.model.GraphEdge
import com.lessplain.model.UnderstandingGraph

/** 保留所有前向阅读分支，循环内按 Agent 给出的节点顺序识别回向关系。 */
internal fun forwardReadingEdges(graph: UnderstandingGraph): List<GraphEdge> {
    val nodeOrder = graph.nodes.mapIndexed { index, node -> node.id to index }.toMap()
    val edges = graph.edges.filter { edge ->
        (edge.relation == "control_flow" || edge.relation == "call") &&
            edge.from in nodeOrder && edge.to in nodeOrder && edge.from != edge.to
    }
    // 输入已按拓扑顺序排列时不可能含环，长链无需搜索强连通分量。
    if (edges.all { nodeOrder.getValue(it.from) < nodeOrder.getValue(it.to) }) return edges
    val outgoing = edges.groupBy { it.from }
    var nextComponent = 0
    var nextIndex = 0
    val indices = mutableMapOf<String, Int>()
    val lowLinks = mutableMapOf<String, Int>()
    val stack = ArrayDeque<String>()
    val onStack = mutableSetOf<String>()
    val component = mutableMapOf<String, Int>()

    // 显式记录每一层尚未查看的出边。即使末端回到入口，也不占用 JVM 调用栈。
    class Frame(val id: String, val edges: Iterator<GraphEdge>)
    val frames = ArrayDeque<Frame>()
    fun enter(id: String) {
        val index = nextIndex++
        indices[id] = index
        lowLinks[id] = index
        stack.addLast(id)
        onStack.add(id)
        frames.addLast(Frame(id, outgoing[id].orEmpty().iterator()))
    }

    for (node in graph.nodes) {
        if (node.id in indices) continue
        enter(node.id)
        while (frames.isNotEmpty()) {
            val frame = frames.last()
            val id = frame.id
            if (frame.edges.hasNext()) {
                val target = frame.edges.next().to
                if (target !in indices) enter(target)
                else if (target in onStack) {
                    lowLinks[id] = minOf(lowLinks.getValue(id), indices.getValue(target))
                }
                continue
            }
            frames.removeLast()
            val low = lowLinks.getValue(id)
            frames.lastOrNull()?.id?.let { parent -> lowLinks[parent] = minOf(lowLinks.getValue(parent), low) }
            if (low != indices.getValue(id)) continue
            while (true) {
                val member = stack.removeLast()
                onStack.remove(member)
                component[member] = nextComponent
                if (member == id) break
            }
            nextComponent++
        }
    }

    // 循环内保留符合阅读顺序的后续路线，不为回边设置提示。
    return edges.filter { edge ->
        component[edge.from] != component[edge.to] ||
            nodeOrder.getValue(edge.from) < nodeOrder.getValue(edge.to)
    }
}

/** 从每个入口选择稳定的最长后续路线，为 ELK 提供直线提示。 */
internal fun mainlineEdgeIds(graph: UnderstandingGraph): Set<String> {
    val forward = forwardReadingEdges(graph)
    val incoming = forward.groupBy { it.to }
    val remaining = forward.groupingBy { it.from }.eachCount().toMutableMap()
    val choices = forward.groupBy { it.from }
    val lengths = mutableMapOf<String, Int>()
    val bestEdge = mutableMapOf<String, GraphEdge>()
    // 从出口迭代回推，避免长主链占满调用栈。等长时仍按原图边序选择。
    val ready = ArrayDeque(graph.nodes.map { it.id }.filter { it !in remaining })
    while (ready.isNotEmpty()) {
        val id = ready.removeFirst()
        val best = choices[id]?.maxByOrNull { lengths.getValue(it.to) }
        if (best != null) bestEdge[id] = best
        lengths[id] = if (best == null) 0 else 1 + lengths.getValue(best.to)
        for (edge in incoming[id].orEmpty()) {
            val left = remaining.getValue(edge.from) - 1
            remaining[edge.from] = left
            if (left == 0) ready.addLast(edge.from)
        }
    }
    val entries = graph.nodes.map { it.id }.filter { it !in incoming }
    val selected = linkedSetOf<String>()
    for (entry in entries) {
        var current = entry
        while (true) {
            val edge = bestEdge[current] ?: break
            if (!selected.add(edge.id)) break
            current = edge.to
        }
    }
    return selected
}
