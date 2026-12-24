package com.lessplain.diagram.layout.cluster

import com.lessplain.diagram.geometry.LayoutDirection
import com.lessplain.diagram.layout.DiagramLayoutInput
import com.lessplain.diagram.layout.benchmark.groupedFlowFixture
import com.lessplain.diagram.layout.portCapacity
import com.lessplain.diagram.layout.reserveDiagramPorts
import com.lessplain.diagram.routing.clusterRouteDefects
import com.lessplain.model.GraphEdge
import com.lessplain.model.GraphNode
import com.lessplain.model.UnderstandingGraph
import kotlin.test.*
import org.junit.jupiter.api.Test

class DirectClusterLayoutTest {
    private val nodes = listOf("entry", "check", "pass", "reject", "finish").map { GraphNode(it, it) }
    private val edges = listOf(
        GraphEdge("in", "entry", "check", "call"),
        GraphEdge("ok", "check", "pass", "control_flow", "允许"),
        GraphEdge("stop", "check", "reject", "control_flow", "跳过此操作"),
        GraphEdge("exit", "check", "finish", "control_flow", "已有结果"),
        GraphEdge("success", "pass", "finish", "call"),
        GraphEdge("rejected", "reject", "finish", "call"),
    )

    @Test fun paidArticleDoesNotRequireTheLayeredSolverInEitherDirection() {
        val (graph, groups) = groupedFlowFixture("paid-article-clusters")
        for (direction in LayoutDirection.entries) for (group in groups) {
            val local = UnderstandingGraph(graph.nodes.filter { it.id in group.nodeIds },
                graph.edges.filter { it.from in group.nodeIds && it.to in group.nodeIds })
            val input = reserveDiagramPorts(DiagramLayoutInput.prepare(local, direction), portCapacity(graph))
            val layout = assertNotNull(directClusterLayout(input), "${group.id} $direction")
            assertEquals(local.edges, layout.edges.map { it.edge })
            assertEquals(local.nodes.map { it.id }.toSet(), layout.nodes.keys)
            assertEquals(0, clusterRouteDefects(layout))
        }
    }

    @Test fun bypassBranchAndReorderedNodesHaveStableAndSeparatePorts() {
        val graph = UnderstandingGraph(nodes.reversed(), edges)
        for (direction in LayoutDirection.entries) {
            val input = reserveDiagramPorts(DiagramLayoutInput.prepare(graph, direction), portCapacity(graph))
            val layout = assertNotNull(directClusterLayout(input))
            assertEquals(0, clusterRouteDefects(layout))
            assertEquals(3, layout.edges.count { it.resolvedLabelBounds != null })
            val intoJoin = layout.edges.filter { it.edge.to == "finish" }
            assertEquals(3, intoJoin.map { it.arrowX to it.arrowY }.distinct().size)
            assertEquals(layout.nodes, directClusterLayout(input)?.nodes)
        }
    }

    @Test fun moreComplexGraphsKeepTheirExistingGeneralLayout() {
        val loop = edges + GraphEdge("again", "finish", "check", "call")
        val parallel = edges + edges[2].copy(id = "second")
        val disconnected = edges.dropLast(1)
        for (relations in listOf(loop, parallel, disconnected)) {
            val input = DiagramLayoutInput.prepare(UnderstandingGraph(nodes, relations), LayoutDirection.HORIZONTAL)
            assertNull(directClusterLayout(input))
        }
    }
}
