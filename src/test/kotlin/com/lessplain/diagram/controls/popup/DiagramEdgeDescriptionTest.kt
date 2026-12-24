package com.lessplain.diagram.controls.popup

import com.lessplain.core.graph.FollowUpLayer
import com.lessplain.core.graph.GraphHierarchyEntry
import com.lessplain.core.navigation.StaticExplorer
import com.lessplain.diagram.createUnderstandingDiagram
import com.lessplain.diagram.interaction.DiagramMouseInteraction
import com.lessplain.diagram.interaction.DiagramRouteNavigation
import com.lessplain.diagram.interaction.edgeAt
import com.lessplain.diagram.layout.layoutUnderstandingGraph
import com.lessplain.explore.edgeRelationship
import com.lessplain.model.*
import java.awt.Point
import java.awt.event.MouseEvent
import javax.swing.SwingUtilities
import kotlin.test.*
import org.junit.jupiter.api.Test

class DiagramEdgeDescriptionTest {
    private val graph = UnderstandingGraph(listOf(GraphNode("a", "入口"), GraphNode("b", "模型")),
        listOf(GraphEdge("ab", "a", "b", "call", coverage = "完整源码依据")))

    @Test fun `connection list describes each relationship with localized endpoint labels`() {
        for (relation in listOf("call", "control_flow", "data_flow", "structure", "dependency")) {
            val edge = graph.edges.single().copy(relation = relation)
            assertFalse(edgeRelationship(edge, graph).contains(relation))
            assertTrue(edgeRelationship(edge, graph).endsWith("入口 → 模型"))
        }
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
                val origin = ExpansionRef(record.id, 1, "edge", "ab")
                diagram.expansions.bind(null, listOf(GraphHierarchyEntry("子图", 1, listOf(FollowUpLayer("child", null, origin))))) {}
                assertNotNull(diagram.expansions.edge("ab"))
                val segment = diagram.layout.edges.single().segments.maxBy { kotlin.math.hypot(it.x2 - it.x1, it.y2 - it.y1) }
                val point = Point((400 + ((segment.x1 + segment.x2) / 2 - diagram.center.x) * diagram.zoom).toInt(),
                    (300 + ((segment.y1 + segment.y2) / 2 - diagram.center.y) * diagram.zoom).toInt())
                var opened = 0
                val input = DiagramMouseInteraction(diagram, { _, _ -> fail("不应打开节点菜单") },
                    { edge, _ -> assertEquals("ab", edge.id); opened++ })
                fun event(id: Int, p: Point, button: Int = MouseEvent.BUTTON3) =
                    MouseEvent(diagram, id, 0, 0, p.x, p.y, 1, false, button)
                val path = explorer.path
                val node = diagram.currentNodeId
                val highlighted = diagram.highlightedEdgeIds
                input.mousePressed(event(MouseEvent.MOUSE_PRESSED, point, MouseEvent.BUTTON1))
                input.mouseReleased(event(MouseEvent.MOUSE_RELEASED, point, MouseEvent.BUTTON1))
                assertEquals(0, opened)
                input.mousePressed(event(MouseEvent.MOUSE_PRESSED, point))
                input.mouseReleased(event(MouseEvent.MOUSE_RELEASED, point))
                assertEquals(1, opened)
                assertEquals(path, explorer.path)
                assertEquals(node, diagram.currentNodeId)
                assertEquals(highlighted, diagram.highlightedEdgeIds)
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
