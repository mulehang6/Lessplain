package com.lessplain.explore

import com.lessplain.diagram.createUnderstandingDiagram
import com.lessplain.diagram.interaction.DiagramKeyboardActions
import com.lessplain.diagram.layout.cache.rootClusters
import com.lessplain.diagram.layout.layoutUnderstandingClusters
import com.lessplain.diagram.viewport.focusCluster
import com.lessplain.explore.materials.checkCitation
import com.lessplain.mcp.GraphMcpFixture
import com.lessplain.model.*
import com.lessplain.model.graph.DiagramCluster
import com.lessplain.model.graph.GraphCluster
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
        val grouped = UnderstandingRecord("nested", 1, null, null, "分组", "", null, UnderstandingGraph(
            (1..3).map { GraphNode("n$it", "步骤") }, emptyList(), clusters = groups), 0)
        assertEquals(listOf("订单  ›  校验  ›  入口", "订单  ›  校验  ›  规则", "账户  ›  校验  ›  入口"),
            grouped.rootClusters().map { it.title })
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

    @Test fun toolsStartCollapsedAndKeepStaticNavigation() {
        val nodes = listOf(GraphNode("one", "起点"), GraphNode("two", "终点"))
        val graph = UnderstandingGraph(nodes, listOf(GraphEdge("next", "one", "two", "call")))
        val record = UnderstandingRecord("r", 1, null, null, "?", "", null, graph, 0)
        val layout = layoutUnderstandingClusters(graph, listOf(
            DiagramCluster("g", "同名", setOf("one")), DiagramCluster("h", "同名", setOf("two")),
        ))
        GraphMcpFixture("ReadingActions").use { fixture ->
            fixture.onEdt {
                val diagram = createUnderstandingDiagram(record)
                try {
                    diagram.layout = layout
                    diagram.setSize(640, 480)
                    val dock = ReadingDock(diagram, fixture.graphs, false)
                    val bar = dock.components.first() as javax.swing.JPanel
                    val toggle = bar.components.filterIsInstance<javax.swing.JButton>().single()
                    val tabs = bar.components.filterIsInstance<javax.swing.JPanel>().single()
                    assertFalse(tabs.isVisible)
                    toggle.doClick(0)
                    assertTrue(tabs.isVisible)
                    val actions = tabs.components.filterIsInstance<javax.swing.JButton>()
                    assertEquals(listOf("视角", "变更"), actions.map { it.text })
                    actions[0].doClick(0)
                    val body = dock.components.last() as javax.swing.JPanel
                    assertTrue(body.isVisible)
                    val groupRow = body.components.first() as javax.swing.JPanel
                    assertNull(diagram.inputMap.get(javax.swing.KeyStroke.getKeyStroke("ctrl F")))
                    assertNotNull(diagram.layers.openEvidence)
                    assertFalse(toggle.isSelected)
                    assertTrue(body.components.none { it is javax.swing.JComboBox<*> })
                    assertTrue(groupRow.components.none { it is javax.swing.JComboBox<*> })
                    val all = groupRow.components
                        .filterIsInstance<javax.swing.JButton>().associateBy { it.text }
                    assertFalse("折叠" in all || "展开" in all)
                    all.getValue("全部收起").doClick(0)
                    assertEquals(setOf("g", "h"), diagram.layers.folded.toSet())
                    all.getValue("全部展开").doClick(0)
                    assertTrue(diagram.layers.folded.isEmpty())
                    diagram.layers.fold("h")
                    diagram.focusCluster("h")
                    assertEquals("two", diagram.currentNodeId)
                    assertEquals(layout.nodes.getValue("two").bounds.centerY, diagram.centerY)
                    assertFalse("h" in diagram.layers.folded)
                    val modes = body.components.last() as javax.swing.JPanel
                    val options = modes.components.filterIsInstance<javax.swing.JButton>()
                    assertEquals(listOf("讲解脉络", "目录", "文件", "流程角色"), options.map { it.text })
                    assertEquals("讲解脉络", options.single { it.isSelected }.text)
                    options.first { it.text == "目录" }.doClick(0)
                    assertEquals("目录", diagram.layers.mode)
                    diagram.layers.layoutChanged?.invoke()
                    assertTrue(body.isVisible)
                    assertTrue(actions[0].isSelected)
                    toggle.doClick(0)
                    assertFalse(tabs.isVisible)
                    assertFalse(dock.components.last().isVisible)
                    diagram.layers.changes = setOf("two")
                    diagram.layers.jump("one")
                    DiagramKeyboardActions.move(diagram, 1)
                    assertEquals("two", diagram.currentNodeId)
                    DiagramKeyboardActions.move(diagram, -1)
                    assertEquals("one", diagram.currentNodeId)
                } finally {
                    diagram.dispose()
                }
            }
        }
    }
}
