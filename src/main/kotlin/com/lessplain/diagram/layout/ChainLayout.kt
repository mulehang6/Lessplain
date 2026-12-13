package com.lessplain.diagram.layout

import com.lessplain.diagram.geometry.*
import com.lessplain.diagram.routing.DIAGRAM_LANE_GAP
import java.awt.geom.Path2D
import java.awt.geom.Rectangle2D

/**
 * 独立节点和横向直链已经有确定的层次、端口与通道，无需运行分层求解器。
 * 分叉、汇合、回边或多行组件无法紧凑排下时，交回 ELK。
 */
internal fun chainLayout(input: DiagramLayoutInput): UnderstandingGraphLayout? {
    val graph = input.graph
    if (graph.nodes.isEmpty() || graph.nodes.any { it.kind == "question" }) return null
    if (graph.nodes.size > 1 && input.direction != LayoutDirection.HORIZONTAL) return null
    val next = graph.edges.associateBy { it.from }
    val targets = graph.edges.mapTo(hashSetOf()) { it.to }
    if (next.size != graph.edges.size || targets.size != graph.edges.size) return null
    val nodes = graph.nodes.associateBy { it.id }
    if (nodes.size != graph.nodes.size || graph.edges.any { it.from !in nodes || it.to !in nodes }) return null
    val heads = graph.nodes.filterNot { it.id in targets }
    if (heads.size !in 1..3) return null
    val placed = linkedMapOf<String, PlacedNode>()
    val lines = hashMapOf<String, PlacedEdge>()
    var y = 0.0
    val gap = 8.0 * DIAGRAM_LANE_GAP
    var rowX = 0.0
    var rowHeight = 0.0
    // 单独的节点放在首行，连续的步骤独占一行，保留文件内顺序。
    for (head in heads.sortedBy { it.id in next }) {
        if (head.id !in next) {
            val (w, h) = input.nodeSizes.getValue(head.id)
            placed[head.id] = PlacedNode(head, Rectangle2D.Double(rowX, 0.0, w, h), input.nodeFont)
            rowX += w + 64
            rowHeight = maxOf(rowHeight, h)
            y = rowHeight + 64
            continue
        }
        val chain = generateSequence(head) { n -> next[n.id]?.let { nodes[it.to] } }.toList()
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
    // 可能存在与其他链互不连通的环。
    if (placed.size != graph.nodes.size || lines.size != graph.edges.size) return null
    val edges = graph.edges.map { lines.getValue(it.id) }
    return UnderstandingGraphLayout(placed, edges, graphBounds(placed.values, edges))
}
