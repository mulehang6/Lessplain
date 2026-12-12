package com.lessplain.explore

import com.lessplain.diagram.createUnderstandingDiagram
import com.lessplain.diagram.geometry.PlacedCluster
import com.lessplain.diagram.interaction.DiagramKeyboardActions
import com.lessplain.model.*
import java.awt.geom.Rectangle2D
import javax.swing.SwingUtilities
import kotlin.test.*
import org.junit.jupiter.api.Test

class LayersTest {
    @Test fun nestedNamesRemainScopedAndCompositionKeepsOrigins() {
        val groups = listOf(
            GraphCluster("a", "入口", listOf("n1"), listOf("订单", "校验")),
            GraphCluster("b", "规则", listOf("n2"), listOf("订单", "校验")),
            GraphCluster("c", "入口", listOf("n3"), listOf("账户", "校验")),
        )
        val visible = groups.map { PlacedCluster(it.id, it.title, Rectangle2D.Double(0.0, 0.0, 300.0, 100.0)) }
        val options = groupChoices(visible, groups)
        val validation = options.filter { "校验" in it.title }
        assertEquals(listOf(listOf("a", "b"), listOf("c")), validation.map { it.ids })
        val anchor = SourceAnchor("Foo.kt", null, "return true", "hash", 1)
        val node = GraphNode("same", "入口", anchor = anchor)
        val source = UnderstandingRecord("a", 2, null, null, "订单", "", null, UnderstandingGraph(listOf(node), emptyList()), 0)
        val citation = GraphCitation("a", 2, "same")
        val second = source.copy(id = "b", question = "账户",
            graph = UnderstandingGraph(listOf(node.copy(citation = citation)), emptyList()))
        val view = composeRecords(listOf(source, second))
        view.record.graph.validate()
        assertEquals(2, view.targets.size)
        assertEquals("dependency", view.record.graph.edges.single().relation)
        assertTrue(composeRecords(listOf(source.copy(revision = 3), second)).record.graph.edges.isEmpty())
        assertNull(checkCitation(citation, { source }) { _, _ -> false })
        assertNotNull(checkCitation(citation, { source }) { _, _ -> true })
        assertNotNull(checkCitation(citation, { null }) { _, _ -> false })
        assertNotNull(checkCitation(citation, { second }) { _, _ -> false })
    }

    @Test fun narrowActionListsKeepAnOverflowMenu() {
        SwingUtilities.invokeAndWait {
            val buttons = List(5) { button("操作 $it") {} }
            val bar = DockButtons(buttons)
            bar.setSize(150, 30)
            bar.doLayout()
            assertTrue(buttons.any { !it.isVisible })
            assertTrue(bar.components.last().isVisible)
            assertTrue(bar.components.filter { it.isVisible }.all { it.x + it.width <= 150 })
            bar.setSize(800, 30)
            bar.doLayout()
            assertTrue(buttons.all { it.isVisible })
            assertFalse(bar.components.last().isVisible)
        }
    }

    @Test fun arrowsDuringReplayDoNotInventStaticBranches() {
        val nodes = listOf(GraphNode("one", "起点"), GraphNode("two", "终点"))
        val record = UnderstandingRecord("r", 1, null, null, "?", "", null, UnderstandingGraph(nodes, emptyList()), 0)
        SwingUtilities.invokeAndWait {
            val diagram = createUnderstandingDiagram(record)
            try {
                var event = 0
                diagram.layers.replayStep = { event += it }
                DiagramKeyboardActions.move(diagram, 1)
                assertEquals(1, event)
                assertEquals("one", diagram.currentNodeId)
                DiagramKeyboardActions.move(diagram, -1)
                assertEquals(0, event)
            } finally {
                diagram.dispose()
            }
        }
    }
}
