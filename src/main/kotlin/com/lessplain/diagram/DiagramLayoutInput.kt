package com.lessplain.diagram

import java.awt.Font
import com.lessplain.model.UnderstandingGraph
import com.lessplain.model.branchNodeIds

/** 调用 ELK 前准备已测量且不依赖界面工具包的输入。 */
internal data class DiagramLayoutInput(
    val graph: UnderstandingGraph,
    val direction: LayoutDirection,
    val clusters: List<DiagramCluster>,
    val nodeSizes: Map<String, Pair<Double, Double>>,
    val edgeLabels: Map<String, String>,
    val nodeFont: Font = DiagramTextMetrics.font(),
) {
    companion object {
        fun prepare(graph: UnderstandingGraph, direction: LayoutDirection,
            clusters: List<DiagramCluster> = emptyList(),
            labels: Map<String, String> = structuralEdgeLabels(graph)): DiagramLayoutInput {
            val questionIndex = graph.edges.isEmpty() && graph.nodes.all { it.kind == "question" }
            val branches = graph.branchNodeIds()
            val font = DiagramTextMetrics.font()
            return DiagramLayoutInput(graph, direction, clusters,
                graph.nodes.associate { it.id to DiagramTextMetrics.nodeSize(it.label, questionIndex, it.id in branches, font) },
                labels,
                nodeFont = font,
            )
        }
    }
}
