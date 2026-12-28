package com.lessplain.diagram.layout

import com.lessplain.diagram.geometry.*
import com.lessplain.diagram.routing.DIAGRAM_LANE_GAP
import com.lessplain.model.GraphEdge
import com.lessplain.model.GraphNode
import java.awt.geom.Path2D
import java.awt.geom.Rectangle2D

/**
 * 独立节点和直链已经有确定的层次、端口与通道，无需运行分层求解器。
 * 横排让每条链独占一行。竖排每行最多放两条链，短链和独立节点优先。
 */
internal fun chainLayout(input: DiagramLayoutInput): UnderstandingGraphLayout? {
    val graph = input.graph
    if (graph.nodes.isEmpty() || graph.nodes.any { it.kind == "question" }) return null
    // 无依赖的对比项保持输入顺序。让出悬停动作的高度，不给每项套分组或添加流程线。
    if (input.changeList) {
        var y = 0.0
        val width = input.nodeSizes.values.maxOf { it.first }
        val items = graph.nodes.associate { node ->
            val (w, h) = input.nodeSizes.getValue(node.id)
            val bounds = Rectangle2D.Double((width - w) / 2, y, w, h)
            y += h + 40
            node.id to PlacedNode(node, bounds, input.nodeFont)
        }
        return UnderstandingGraphLayout(items, emptyList(), graphBounds(items.values, emptyList()))
    }
    val next = graph.edges.associateBy { it.from }
    val targets = graph.edges.mapTo(hashSetOf()) { it.to }
    if (next.size != graph.edges.size || targets.size != graph.edges.size) return null
    val nodes = graph.nodes.associateBy { it.id }
    if (nodes.size != graph.nodes.size || graph.edges.any { it.from !in nodes || it.to !in nodes }) return null
    val heads = graph.nodes.filterNot { it.id in targets }
    if (heads.size !in 1..3) return null
    val chains = heads.map { head -> generateSequence(head) { n -> next[n.id]?.let { nodes[it.to] } }.toList() }
    // 存在与其他链互不连通的环。
    if (chains.sumOf { it.size } != nodes.size) return null
    val placed = linkedMapOf<String, PlacedNode>()
    val lines = hashMapOf<String, PlacedEdge>()
    if (input.direction == LayoutDirection.VERTICAL) {
        verticalChains(input, chains.sortedBy { it.size }, next, placed, lines)
    } else {
        horizontalChains(input, chains.sortedBy { it.size > 1 }, next, placed, lines)
    }
    if (lines.size != graph.edges.size) return null
    val edges = graph.edges.map { lines.getValue(it.id) }
    return UnderstandingGraphLayout(placed, edges, graphBounds(placed.values, edges))
}

private fun horizontalChains(
    input: DiagramLayoutInput, chains: List<List<GraphNode>>, next: Map<String, GraphEdge>,
    placed: MutableMap<String, PlacedNode>, lines: MutableMap<String, PlacedEdge>,
) {
    var y = 0.0
    val gap = 8.0 * DIAGRAM_LANE_GAP
    var rowX = 0.0
    var rowHeight = 0.0
    // 单独的节点放在首行，连续的步骤独占一行，保留文件内顺序。
    for (chain in chains) {
        if (chain.size == 1) {
            val head = chain.single()
            val (w, h) = input.nodeSizes.getValue(head.id)
            placed[head.id] = PlacedNode(head, Rectangle2D.Double(rowX, 0.0, w, h), input.nodeFont)
            rowX += w + 64
            rowHeight = maxOf(rowHeight, h)
            y = rowHeight + 64
            continue
        }
        val height = chain.maxOf { input.nodeSizes.getValue(it.id).second }
        val mid = y + height / 2
        var x = 0.0
        for (node in chain) {
            val (w, h) = input.nodeSizes.getValue(node.id)
            placed[node.id] = PlacedNode(node, Rectangle2D.Double(x, mid - h / 2, w, h), input.nodeFont)
            val edge = next[node.id] ?: break
            val size = input.edgeLabels[edge.id]?.let(DiagramTextMetrics::edgeLabelSize)
            val start = x + w
            x = start + if (size == null) gap else 2 * gap + size.first
            val label = size?.let { Rectangle2D.Double(start + gap, mid - it.second / 2, it.first, it.second) }
            val path = Path2D.Double().apply { moveTo(start, mid); lineTo(x, mid) }
            lines[edge.id] = PlacedEdge(edge, path, x, mid, x - start, 0.0, (x + start) / 2, mid, label,
                reserveSummary = size != null && edge.condition.isNullOrBlank())
        }
        y += height + 64
    }
}

private fun verticalChains(
    input: DiagramLayoutInput, chains: List<List<GraphNode>>, next: Map<String, GraphEdge>,
    placed: MutableMap<String, PlacedNode>, lines: MutableMap<String, PlacedEdge>,
) {
    val gap = 78.0
    var y = 0.0
    for (row in chains.chunked(2)) {
        var x = 0.0
        var bottom = y
        for (chain in row) {
            val half = chain.maxOf { input.nodeSizes.getValue(it.id).first } / 2.0
            val labels = chain.mapNotNull { node ->
                val edge = next[node.id] ?: return@mapNotNull null
                input.edgeLabels[edge.id]?.let { edge.id to DiagramTextMetrics.edgeLabelSize(it) }
            }.toMap()
            // 条件放在竖线左侧，预留文字间距和描边，避免遮挡路径动画。
            val mid = x + maxOf(half, (labels.values.maxOfOrNull { it.first } ?: 0.0) + 11.0)
            var top = y
            for (node in chain) {
                val (w, h) = input.nodeSizes.getValue(node.id)
                placed[node.id] = PlacedNode(node, Rectangle2D.Double(mid - w / 2, top, w, h), input.nodeFont)
                top += h
                val edge = next[node.id] ?: break
                val size = labels[edge.id]
                val start = top
                top += if (size == null) gap else 2 * gap + size.second
                val label = size?.let { Rectangle2D.Double(mid - it.first - 8.5, start + gap, it.first, it.second) }
                val path = Path2D.Double().apply { moveTo(mid, start); lineTo(mid, top) }
                lines[edge.id] = PlacedEdge(edge, path, mid, top, 0.0, top - start, label?.centerX ?: mid,
                    (start + top) / 2, label, reserveSummary = size != null && edge.condition.isNullOrBlank())
            }
            bottom = maxOf(bottom, top)
            x = mid + half + 64
        }
        y = bottom + 64
    }
}
