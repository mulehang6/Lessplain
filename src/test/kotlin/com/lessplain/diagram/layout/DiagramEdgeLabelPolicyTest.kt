package com.lessplain.diagram.layout

import com.lessplain.diagram.edgeLayout
import com.lessplain.diagram.geometry.edgeLabelBounds
import com.lessplain.diagram.geometry.structuralEdgeLabels
import com.lessplain.diagram.geometry.visibleEdgeLabel
import com.lessplain.diagram.render.DiagramEdgePainter
import com.lessplain.model.GraphEdge
import com.lessplain.model.GraphNode
import com.lessplain.model.UnderstandingGraph
import java.awt.image.BufferedImage
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class DiagramEdgeLabelPolicyTest {
    @Test fun `only structural summaries reserve space and condition takes priority`() {
        val edges = listOf(
            GraphEdge("linear", "a", "b", "control_flow", summary = "进入检查"),
            GraphEdge("branch", "b", "c", "control_flow", summary = "😀".repeat(18)),
            GraphEdge("condition", "b", "d", "control_flow", condition = "已通过", summary = "不显示"),
            GraphEdge("merge1", "c", "e", "control_flow", summary = "汇合"),
            GraphEdge("merge2", "d", "e", "control_flow", summary = "返回结果"),
        )
        val graph = UnderstandingGraph(listOf("a", "b", "c", "d", "e").map { GraphNode(it, it) }, edges)
        val labels = structuralEdgeLabels(graph)
        assertNull(labels["linear"])
        assertEquals("😀".repeat(15) + "…", labels["branch"])
        assertEquals("已通过", labels["condition"])
        assertEquals("汇合", labels["merge1"])
        val placed = layoutUnderstandingGraph(graph).edges.associateBy { it.edge.id }
        assertNull(placed.getValue("linear").resolvedLabelBounds)
        assertNotNull(placed.getValue("branch").resolvedLabelBounds)
        assertNotNull(placed.getValue("merge2").resolvedLabelBounds)
    }

    @Test fun `linear summary appears in candidate highlight without relayout`() {
        val edge = GraphEdge("ab", "a", "b", "control_flow", summary = "交给 Agent")
        val graph = UnderstandingGraph(listOf(GraphNode("a", "起点"), GraphNode("b", "终点")), listOf(edge))
        val placed = layoutUnderstandingGraph(graph).edges.single()
        val label = assertNotNull(edgeLabelBounds(placed, visibleEdgeLabel(edge, true)))
        assertTrue(label.width > 0)
        val image = BufferedImage(360, 360, BufferedImage.TYPE_INT_ARGB)
        val g = image.createGraphics()
        try {
            g.translate(100, 100)
            DiagramEdgePainter.paint(g, edgeLayout(listOf(placed)), emptySet(), false, 0f, choiceIds = setOf(edge.id))
        } finally { g.dispose() }
        val x = (label.centerX + 100).toInt()
        val y = (label.centerY + 100).toInt()
        assertTrue(image.getRGB(x, y) != 0)
    }
}
