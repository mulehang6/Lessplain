package com.lessplain.diagram.layout

import com.lessplain.diagram.geometry.LayoutDirection
import com.lessplain.model.GraphEdge
import com.lessplain.model.GraphNode
import com.lessplain.model.UnderstandingGraph
import kotlin.test.*
import org.junit.jupiter.api.Test

class ChainLayoutTest {
    private val nodes = listOf(GraphNode("c", "结果"), GraphNode("b", "校验"), GraphNode("a", "请求"))
    private val ab = GraphEdge("ab", "a", "b", "control_flow", condition = "允许继续")
    private val bc = GraphEdge("bc", "b", "c", "control_flow")
    private fun input(vararg edges: GraphEdge, direction: LayoutDirection = LayoutDirection.HORIZONTAL) =
        DiagramLayoutInput.prepare(UnderstandingGraph(nodes, edges.toList()), direction, labels = mapOf("ab" to "允许继续"))

    @Test fun chainKeepsLabelsAndOriginalEdgeOrder() {
        val layout = assertNotNull(chainLayout(input(bc, ab)))
        assertEquals(listOf(bc, ab), layout.edges.map { it.edge })
        val label = assertNotNull(layout.edges.last().resolvedLabelBounds)
        assertTrue(layout.nodes.getValue("a").bounds.maxX < label.minX)
        assertTrue(label.maxX < layout.nodes.getValue("b").bounds.minX)
        assertTrue(layout.edges.all { it.segments.single().x1 < it.segments.single().x2 })
    }

    @Test fun verticalLabelsUseTheClearSpaceBesideTheLine() {
        val layout = assertNotNull(chainLayout(input(bc, ab, direction = LayoutDirection.VERTICAL)))
        val step = layout.edges.last()
        val label = assertNotNull(step.resolvedLabelBounds)
        assertTrue(layout.nodes.getValue("a").bounds.maxY < label.minY)
        assertTrue(label.maxY < layout.nodes.getValue("b").bounds.minY)
        assertTrue(label.maxX < step.arrowX)
        assertTrue(layout.edges.all { it.segments.single().y1 < it.segments.single().y2 })
    }

    @Test fun complexOrIncompleteChainsUseGeneralLayout() {
        assertNull(chainLayout(input(ab, bc.copy(from = "a"))))
        assertNull(chainLayout(input(ab, bc.copy(from = "c", to = "b"))))
        assertNull(chainLayout(input(ab, bc.copy(to = "a"))))
        assertNull(chainLayout(input(ab.copy(to = "unknown"))))
        assertNotNull(chainLayout(input(ab)))
        assertNotNull(chainLayout(input()))
    }
}
