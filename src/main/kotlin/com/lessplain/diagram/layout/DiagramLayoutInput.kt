package com.lessplain.diagram.layout

import com.lessplain.diagram.geometry.DiagramTextMetrics
import com.lessplain.diagram.geometry.LayoutDirection
import com.lessplain.diagram.geometry.structuralEdgeLabels
import com.lessplain.diagram.routing.DIAGRAM_LANE_GAP
import com.lessplain.model.UnderstandingGraph
import com.lessplain.model.graph.branchNodeIds
import java.awt.Font
import kotlin.math.max

/** 调用 ELK 前准备已测量且不依赖界面工具包的输入。 */
internal data class DiagramLayoutInput(
    val graph: UnderstandingGraph,
    val direction: LayoutDirection,
    val nodeSizes: Map<String, Pair<Double, Double>>,
    val edgeLabels: Map<String, String>,
    val nodeFont: Font = DiagramTextMetrics.font(),
    val changeList: Boolean = graph.edges.isEmpty() && graph.nodes.all { it.change != null },
) {
    companion object {
        fun prepare(graph: UnderstandingGraph, direction: LayoutDirection,
            labels: Map<String, String> = structuralEdgeLabels(graph),
            detail: com.lessplain.diagram.detail.DetailSize? = null,
        ): DiagramLayoutInput {
            val questionIndex = graph.edges.isEmpty() && graph.nodes.all { it.kind == "question" }
            val branches = graph.branchNodeIds()
            val font = DiagramTextMetrics.font()
            return DiagramLayoutInput(graph, direction,
                graph.nodes.associate {
                    val size = DiagramTextMetrics.nodeSize(it, questionIndex, it.id in branches, font)
                    it.id to if (detail?.node == it.id) detail.reserve(size) else size
                },
                labels,
                nodeFont = font,
            )
        }
    }
}

/** 局部布局前预留容量，避免密集节点将独立端口挤在一起。 */
internal fun portCapacity(fullGraph: UnderstandingGraph): Map<String, Int> {
    val outgoing = fullGraph.edges.groupingBy { it.from }.eachCount()
    val incoming = fullGraph.edges.groupingBy { it.to }.eachCount()
    return fullGraph.nodes.associate { it.id to max(outgoing[it.id] ?: 0, incoming[it.id] ?: 0) }
}

internal fun reserveDiagramPorts(input: DiagramLayoutInput, ports: Map<String, Int>): DiagramLayoutInput {
    return input.copy(nodeSizes = input.nodeSizes.mapValues { (id, dimensions) ->
        val capacity = ports.getValue(id)
        val length = 24.0 + capacity * DIAGRAM_LANE_GAP * 2
        if (input.direction == LayoutDirection.VERTICAL) max(dimensions.first, length) to dimensions.second
        else dimensions.first to max(dimensions.second, length)
    })
}
