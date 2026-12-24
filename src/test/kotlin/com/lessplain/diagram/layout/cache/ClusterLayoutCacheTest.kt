package com.lessplain.diagram.layout.cache

import com.lessplain.diagram.geometry.LayoutDirection
import com.lessplain.diagram.layout.DiagramLayoutInput
import com.lessplain.diagram.layout.cluster.rankedClusterLayout
import com.lessplain.model.GraphEdge
import com.lessplain.model.GraphNode
import com.lessplain.model.UnderstandingGraph
import kotlin.test.*
import org.junit.jupiter.api.Test

class ClusterLayoutCacheTest {
    private val graph = UnderstandingGraph(
        (0..4).map { GraphNode("v$it", "节点 $it") },
        listOf("01", "02", "13", "23", "34").map {
            GraphEdge(it, "v${it.first()}", "v${it.last()}", "call", summary = "路径 $it")
        },
    )

    @Test fun `same geometry returns current evidence and unreserved descriptions`() {
        val input = DiagramLayoutInput.prepare(graph, LayoutDirection.VERTICAL)
        val first = ClusterLayoutCache.layout(input)
        val changed = graph.copy(
            nodes = graph.nodes.map { it.copy(label = "新版", evidenceIds = listOf("new")) },
            edges = graph.edges.map { it.copy(coverage = "updated", summary = if (it.id == "34") "新描述" else it.summary) },
        )
        val current = ClusterLayoutCache.layout(DiagramLayoutInput.prepare(changed, input.direction))
        assertSame(first.nodes.getValue("v0").bounds, current.nodes.getValue("v0").bounds)
        assertEquals(changed.nodes, changed.nodes.map { current.nodes.getValue(it.id).node })
        assertEquals(changed.edges, current.edges.map { it.edge })
        val resized = input.copy(nodeSizes = input.nodeSizes + ("v0" to (520.0 to 80.0)))
        assertEquals(520.0, ClusterLayoutCache.layout(resized).nodes.getValue("v0").bounds.width)
        val relabeled = graph.copy(edges = graph.edges.map { it.copy(condition = "发生变化") })
        val next = ClusterLayoutCache.layout(DiagramLayoutInput.prepare(relabeled, input.direction))
        assertTrue(next.edges.all { it.layoutLabel == "发生变化" && !it.reserveSummary })
    }

    @Test fun `ranked layout accepts narrow ordered layers and rejects back edges or wide fans`() {
        for (direction in LayoutDirection.entries) {
            fun attempt(g: UnderstandingGraph) = rankedClusterLayout(DiagramLayoutInput.prepare(g, direction))
            assertNotNull(attempt(graph))
            assertNull(attempt(graph.copy(edges = graph.edges + GraphEdge("40", "v4", "v0", "call"))))
            assertNull(attempt(graph.copy(edges = (1..4).map { GraphEdge("0$it", "v0", "v$it", "call") })))
        }
    }
}
