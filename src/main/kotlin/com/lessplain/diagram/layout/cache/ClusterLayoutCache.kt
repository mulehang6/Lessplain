package com.lessplain.diagram.layout.cache

import com.lessplain.diagram.geometry.UnderstandingGraphLayout
import com.lessplain.diagram.layout.DiagramLayoutInput
import com.lessplain.diagram.layout.ElkGraphLayoutAdapter
import com.lessplain.diagram.layout.cluster.directClusterLayout
import com.lessplain.diagram.layout.cluster.rankedClusterLayout
import com.lessplain.model.GraphEdge
import com.lessplain.model.GraphNode
import com.lessplain.model.UnderstandingGraph
import java.util.Collections

/**
 * 折叠相邻组、切换细讲或更新证据时复用未改变的组内几何。
 * 键只含有序拓扑、实际标签、尺寸、字体和方向。值不持有源码、细讲或历史记录。
 * 仅索引读写加锁，两个画布可独立计算。调用方平移时会复制路径与矩形。
 */
internal object ClusterLayoutCache {
    private val layouts = Collections.synchronizedMap(
        object : LinkedHashMap<DiagramLayoutInput, UnderstandingGraphLayout>(32, 0.75f, true) {
            override fun removeEldestEntry(
                eldest: MutableMap.MutableEntry<DiagramLayoutInput, UnderstandingGraphLayout>?,
            ) = size > 32
        },
    )

    fun layout(input: DiagramLayoutInput): UnderstandingGraphLayout {
        val graph = input.graph
        if (graph.nodes.size !in 3..64 || graph.edges.size > 128) return solve(input)
        val labels = mutableMapOf<String, String>()
        val shape = UnderstandingGraph(
            graph.nodes.map { GraphNode(it.id, "", it.kind) },
            graph.edges.map { edge ->
                val label = input.edgeLabels[edge.id]?.also { labels[edge.id] = it }
                val summary = edge.condition.isNullOrBlank()
                GraphEdge(edge.id, edge.from, edge.to, edge.relation,
                    condition = if (summary) null else label, summary = if (summary) label else null)
            },
        )
        val key = input.copy(graph = shape, edgeLabels = labels)
        val geometry = layouts.getOrPut(key) { solve(key) }
        val nodes = graph.nodes.associateBy { it.id }
        val edges = graph.edges.associateBy { it.id }
        return geometry.copy(
            nodes = geometry.nodes.mapValues { (id, placed) -> placed.copy(node = nodes.getValue(id)) },
            edges = geometry.edges.map { it.copy(edge = edges.getValue(it.edge.id)) },
        )
    }

    private fun solve(input: DiagramLayoutInput): UnderstandingGraphLayout =
        directClusterLayout(input) ?: rankedClusterLayout(input)
        ?: ElkGraphLayoutAdapter.layout(input, separateLanes = true)
}
