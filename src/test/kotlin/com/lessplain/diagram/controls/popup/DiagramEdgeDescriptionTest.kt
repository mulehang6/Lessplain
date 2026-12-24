package com.lessplain.diagram.controls.popup

import com.lessplain.core.navigation.StaticExplorer
import com.lessplain.diagram.createUnderstandingDiagram
import com.lessplain.diagram.interaction.DiagramMouseInteraction
import com.lessplain.diagram.interaction.DiagramRouteNavigation
import com.lessplain.diagram.interaction.edgeAt
import com.lessplain.diagram.layout.layoutUnderstandingGraph
import com.lessplain.model.*
import java.awt.Point
import java.awt.event.MouseEvent
import javax.swing.SwingUtilities
import kotlin.test.*
import org.junit.jupiter.api.Test

class DiagramEdgeDescriptionTest {
    private val graph = UnderstandingGraph(listOf(GraphNode("a", "入口"), GraphNode("b", "模型")),
        listOf(GraphEdge("ab", "a", "b", "call", coverage = "完整源码依据")))

    @Test fun `manual evidence retains the whole summary and localized relationship`() {
        val summary = "<tag>& 中文 😀".repeat(200)
        for (relation in listOf("call", "control_flow", "data_flow", "structure", "dependency")) {
            val edge = graph.edges.single().copy(relation = relation, summary = summary)
            assertFalse(edgeRelationship(edge, graph).contains(relation))
            assertTrue(edgeEvidenceText(edge, graph).contains(summary))
        }
    }

    @Test fun `details include unabridged coverage conditions and all referenced evidence`() {
        val anchor = SourceAnchor("src/A.kt", "run", "fun run() {\n    save()\n}", "v")
        val edge = graph.edges.single().copy(coverage = "完整依据".repeat(2000), condition = "ready",
            evidenceIds = listOf("proof"), inferred = true)
        val data = graph.copy(evidence = listOf(Evidence("proof", anchor, "说明", listOf(anchor.copy(path = "src/B.kt")))))
        val full = edgeEvidenceText(edge, data)
        assertTrue(full.contains(edge.coverage!!))
        assertTrue(full.contains("条件：ready"))
        assertTrue(full.contains(anchor.text))
        assertTrue(full.contains("src/B.kt"))
        assertTrue(full.contains("说明"))
    }

    @Test fun `right edge menu does not select a path and right drag still pans`() {
        SwingUtilities.invokeAndWait {
            val record = UnderstandingRecord("root", 1, null, null, "测试", "", null, graph, 0)
            val diagram = createUnderstandingDiagram(record)
            val explorer = StaticExplorer(graph)
            val navigation = DiagramRouteNavigation(diagram, explorer, {})
            try {
                diagram.setSize(800, 600)
                diagram.layout = layoutUnderstandingGraph(graph)
                val segment = diagram.layout.edges.single().segments.maxBy { kotlin.math.hypot(it.x2 - it.x1, it.y2 - it.y1) }
                val point = Point((400 + ((segment.x1 + segment.x2) / 2 - diagram.center.x) * diagram.zoom).toInt(),
                    (300 + ((segment.y1 + segment.y2) / 2 - diagram.center.y) * diagram.zoom).toInt())
                var opened = 0
                val input = DiagramMouseInteraction(diagram, { _, _ -> fail("不应打开节点菜单") },
                    { edge, _ -> assertEquals("ab", edge.id); opened++ })
                fun event(id: Int, p: Point) = MouseEvent(diagram, id, 0, 0, p.x, p.y, 1, false, MouseEvent.BUTTON3)
                val path = explorer.path
                val node = diagram.currentNodeId
                input.mousePressed(event(MouseEvent.MOUSE_PRESSED, point))
                input.mouseReleased(event(MouseEvent.MOUSE_RELEASED, point))
                assertEquals(1, opened)
                assertEquals(path, explorer.path)
                assertEquals(node, diagram.currentNodeId)
                val center = diagram.center
                input.mousePressed(event(MouseEvent.MOUSE_PRESSED, point))
                val end = Point(point.x + 20, point.y + 10)
                input.mouseDragged(event(MouseEvent.MOUSE_DRAGGED, end))
                input.mouseReleased(event(MouseEvent.MOUSE_RELEASED, end))
                assertEquals(1, opened)
                assertNotEquals(center, diagram.center)
                val duplicate = diagram.layout.edges.single().copy(edge = graph.edges.single().copy(id = "duplicate"))
                diagram.layout = diagram.layout.copy(edges = diagram.layout.edges + duplicate)
                diagram.centerX = center.x; diagram.centerY = center.y
                assertNull(diagram.edgeAt(point))
            } finally { navigation.close(); diagram.dispose() }
        }
    }
}
