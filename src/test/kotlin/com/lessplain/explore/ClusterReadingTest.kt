package com.lessplain.explore

import com.lessplain.diagram.createUnderstandingDiagram
import com.lessplain.diagram.geometry.LayoutDirection
import com.lessplain.diagram.layout.cluster.readingClusterPhases
import com.lessplain.diagram.layout.layoutUnderstandingClusters
import com.lessplain.diagram.layout.positionUnderstandingNodes
import com.lessplain.mcp.GraphMcpFixture
import com.lessplain.model.*
import com.lessplain.model.graph.DiagramCluster
import java.awt.Component
import java.awt.Container
import java.awt.geom.Point2D
import java.awt.geom.Rectangle2D
import javax.swing.JButton
import javax.swing.JList
import javax.swing.JTextField
import kotlin.math.abs
import kotlin.test.*

class ClusterReadingTest {
    private val ids = listOf("入口", "消费一", "消费二", "汇总")
    private val graph = UnderstandingGraph(ids.map { GraphNode(it, it) }, listOf(
        GraphEdge("a", ids[0], ids[1], "call"), GraphEdge("b", ids[0], ids[2], "call"),
        GraphEdge("c", ids[1], ids[3], "data_flow"), GraphEdge("d", ids[2], ids[3], "data_flow"),
        GraphEdge("retry", ids[3], ids[0], "control_flow", "重试"),
    ))
    private val groups = ids.map { DiagramCluster("g$it", it, setOf(it)) }

    @Test fun joinPrecedesRetryAndArrowsHitTheRightFrame() {
        val phases = readingClusterPhases(graph, groups)
        assertEquals(listOf(0, 1, 1, 2), groups.map { phases[it.id] })
        fun distance(box: Rectangle2D, x: Double, y: Double) = minOf(
            abs(box.minX - x), abs(box.maxX - x), abs(box.minY - y), abs(box.maxY - y))
        for (direction in LayoutDirection.entries) {
            val layout = layoutUnderstandingClusters(graph, groups, direction)
            assertEquals(graph.edges.map { it.id }, layout.connections.keys.toList())
            for (link in layout.connections.values) {
                val entry = assertNotNull(link.entry)
                val exit = assertNotNull(link.exit)
                assertTrue(distance(link.to.bounds, entry.point.x, entry.point.y) < 0.01)
                assertTrue(distance(link.from.bounds, exit.point.x, exit.point.y) < 0.01)
                assertTrue(link.to.bounds.contains(entry.point.x + entry.dx, entry.point.y + entry.dy))
                assertFalse(link.from.bounds.contains(exit.point.x + exit.dx, exit.point.y + exit.dy))
            }
        }
    }

    @Test fun movingTheEntryKeepsOtherGroupsFixedAndTheirNodesClear() {
        val before = layoutUnderstandingClusters(graph, groups)
        val entry = before.nodes.getValue("入口").bounds
        val moved = positionUnderstandingNodes(graph, before,
            mapOf("入口" to Point2D.Double(entry.x + 35, entry.y - 40)))
        assertEquals(before.nodes - "入口", moved.nodes - "入口")
        assertEquals(before.clusters.drop(1), moved.clusters.drop(1))
        assertTrue(moved.connections.values.all { it.entry != null && it.exit != null })
        moved.connections.values.forEach { link ->
            for ((id, node) in moved.nodes) {
                if (id in link.from.nodeIds || id in link.to.nodeIds) continue
                assertFalse(link.line.segments.any { node.bounds.intersectsLine(it.x1, it.y1, it.x2, it.y2) })
            }
        }
    }

    @Test fun filterPreviewAndFollowAConnectionAcrossFoldedGroups() {
        val record = UnderstandingRecord("linked", 1, null, null, "支付", "", null, graph, 0)
        val layout = layoutUnderstandingClusters(graph, groups)
        GraphMcpFixture("ReadingLinks").use { fixture ->
            fixture.onEdt {
                val diagram = createUnderstandingDiagram(record)
                try {
                    diagram.setSize(900, 600)
                    diagram.layout = layout
                    val dock = ReadingDock(diagram, fixture.graphs, false)
                    fun components(c: Component): List<Component> =
                        listOf(c) + if (c is Container) c.components.flatMap(::components) else emptyList()
                    fun click(text: String) = components(dock).filterIsInstance<JButton>().first { it.text == text }.doClick(0)
                    groups.forEach { diagram.layers.fold(it.id) }
                    dock.connections(listOf("g入口")) {}
                    val items = components(dock).filterIsInstance<JList<*>>().single()
                    assertEquals(3, items.model.size)
                    val original = diagram.currentNodeId
                    val query = components(dock).filterIsInstance<JTextField>().single()
                    query.text = "重试"
                    assertEquals("retry", diagram.layers.activeLink)
                    assertEquals(original, diagram.currentNodeId)
                    click("查看全线")
                    assertEquals(original, diagram.currentNodeId)
                    assertEquals(4, diagram.layers.folded.size)
                    val path = layout.connections.getValue("retry").line.paintBounds
                    val width = diagram.width / diagram.zoom
                    val height = diagram.height / diagram.zoom
                    assertTrue(Rectangle2D.Double(diagram.centerX - width / 2, diagram.centerY - height / 2, width, height)
                        .contains(path))
                    click("到起点")
                    assertEquals("汇总", diagram.currentNodeId)
                    click("到终点")
                    assertEquals("入口", diagram.currentNodeId)
                    assertEquals(setOf("g消费一", "g消费二"), diagram.layers.folded)
                    assertSame(layout, diagram.layout)
                    query.text = "不存在"
                    assertNull(diagram.layers.activeLink)
                } finally {
                    diagram.dispose()
                }
            }
        }
    }
}
