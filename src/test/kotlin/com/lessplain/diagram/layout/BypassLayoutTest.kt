package com.lessplain.diagram.layout

import com.lessplain.diagram.geometry.LayoutDirection
import com.lessplain.diagram.routing.clusterRouteDefects
import com.lessplain.model.GraphEdge
import com.lessplain.model.GraphNode
import com.lessplain.model.UnderstandingGraph
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BypassLayoutTest {
    private val nodes = List(64) { GraphNode("n$it", "步骤 $it" + " 处理".repeat(it % 12)) }
    private val graph = UnderstandingGraph(nodes, nodes.indices.flatMap { i ->
        (1..3).mapNotNull { d ->
            if (i + d >= nodes.size) null
            else GraphEdge("e$i-$d", "n$i", "n${i + d}", "control_flow", if (d == 1) "通过" else null)
        }
    }.reversed())

    private fun layout(g: UnderstandingGraph, direction: LayoutDirection = LayoutDirection.VERTICAL) =
        bypassLayout(reserveDiagramPorts(DiagramLayoutInput.prepare(g, direction), portCapacity(g)))

    @Test fun `both axes preserve edge order labels ports and separate lanes`() {
        for (direction in LayoutDirection.entries) {
            val placed = assertNotNull(layout(graph, direction))
            assertEquals(graph.edges, placed.edges.map { it.edge })
            assertEquals(nodes.size - 1, placed.edges.count { it.resolvedLabelBounds != null })
            assertEquals(0, clusterRouteDefects(placed))
            for (line in placed.edges) {
                val target = placed.nodes.getValue(line.edge.to).bounds
                if (direction == LayoutDirection.VERTICAL) {
                    assertEquals(target.y, line.arrowY)
                    assertTrue(line.arrowX in target.x..target.maxX)
                } else {
                    assertEquals(target.x, line.arrowX)
                    assertTrue(line.arrowY in target.y..target.maxY)
                }
                assertTrue(placed.bounds.contains(line.paintBounds))
            }
        }
    }

    @Test fun `long ordered mainline does not depend on the VM stack`() {
        val graph = UnderstandingGraph(List(12000) { GraphNode("n$it", "步骤 $it") },
            List(11999) { GraphEdge("e$it", "n$it", "n${it + 1}", "call") })
        val expected = graph.edges.map { it.id }
        assertEquals(expected, mainlineEdgeIds(graph).toList())
        val loop = GraphEdge("loop", "n11999", "n0", "control_flow")
        assertEquals(expected, mainlineEdgeIds(graph.copy(edges = graph.edges + loop)).toList())
        assertEquals(expected, mainlineEdgeIds(graph.copy(nodes = graph.nodes.reversed())).toList())
    }

    @Test fun `unsupported graphs fall back before placing partial routes`() {
        val shortcut = graph.edges.first { it.condition == null }
        assertNull(layout(graph.copy(edges = graph.edges + GraphEdge("loop", "n3", "n0", "call"))))
        assertNull(layout(graph.copy(edges = graph.edges.map {
            if (it == shortcut) it.copy(condition = "说明") else it
        })))
        assertNull(layout(graph.copy(edges = graph.edges + graph.edges.last().copy(id = "duplicate"))))
        assertNull(layout(graph.copy(edges = graph.edges.dropLast(1))))
        assertNull(layout(graph.copy(edges = graph.edges + GraphEdge("extra", "n0", "n7", "call"))))
    }
}
