package com.lessplain.diagram.detail

import com.lessplain.core.graph.SourceNode
import com.lessplain.diagram.createUnderstandingDiagram
import com.lessplain.model.*
import java.awt.Point
import java.awt.Rectangle
import java.awt.event.ActionEvent
import java.awt.event.MouseEvent
import java.awt.event.MouseWheelEvent
import java.awt.image.BufferedImage
import javax.swing.SwingUtilities
import kotlin.test.*
import org.junit.jupiter.api.Test

class DetailFanTest {
    private fun anchor(i: Int) = SourceAnchor("src/A.kt", null, "call$i()", "hash", i + 1)
    private val graph = UnderstandingGraph(
        listOf(
            GraphNode("a", "第一个节点", anchor = anchor(0), evidenceIds = (0..11).map { "e$it" }),
            GraphNode("b", "第二个节点", anchor = anchor(12)),
            GraphNode("empty", "没有片段"),
        ),
        listOf(GraphEdge("edge", "a", "b", "call")),
        (11 downTo 0).map { Evidence("e$it", anchor(it), "细节 $it\n这里是完整说明", listOf(anchor(12))) },
    )

    @Test fun `declared order and full notes survive duplicate and dependent anchors`() {
        val details = graph.nodeDetails()
        assertEquals(setOf("a", "b"), details.keys)
        val rows = details.getValue("a")
        assertEquals((0..12).map(::anchor), rows.map { it.anchor })
        assertEquals("细节 0", rows.first().title)
        assertEquals("A.kt:1", rows.first().location)
        assertEquals("call12()", rows.last().title)
        assertEquals(3, graph.copy(nodes = listOf(graph.nodes.first().copy(evidenceIds = listOf("e1"))))
            .nodeDetails().getValue("a").size)
    }

    @Test fun `narrow and scaled windows keep all targets inside and separate`() {
        for ((w, h) in listOf(245 to 165, 320 to 240, 560 to 440, 1000 to 720)) {
            for (i in 0..79) {
                val frame = fanLayout(w, h, 80, i, 1.5f, true, true)
                assertTrue(i in frame.rows && frame.rows.size in 1..4)
                val targets = (frame.controls.values + frame.rows.values)
                for ((n, rect) in targets.withIndex()) {
                    assertTrue(Rectangle(w, h).contains(rect), rect.toString())
                    assertTrue(targets.drop(n + 1).none(rect::intersects))
                }
                assertEquals(i > 0, "UP" in frame.controls)
                assertEquals(i < 79, "DOWN" in frame.controls)
            }
        }
    }

    @Test fun `focus switches source by keyboard pointer and wheel without editing the canvas`() = SwingUtilities.invokeAndWait {
        val record = UnderstandingRecord("r", 1, null, null, "问题", "", null, graph, 0)
        val diagram = createUnderstandingDiagram(record)
        val selected = mutableListOf<Pair<String, NodeDetail>>()
        val fan = diagram.details
        try {
            diagram.setSize(510, 420)
            diagram.doLayout()
            val layout = diagram.layout
            val binding = fan.bind({ SourceNode(record, it) }) { node, row -> selected += node.nodeId to row }
            fun press(key: String) = fan.actionMap[key].actionPerformed(ActionEvent(fan, 0, key))
            fan.open("empty")
            assertFalse(fan.isVisible)
            fan.open("a")
            assertTrue(fan.isVisible)
            assertEquals(0, diagram.getComponentZOrder(fan))
            assertEquals(diagram.size, fan.size)
            press("UP")
            assertEquals(1, selected.size)
            press("DOWN")
            assertEquals(anchor(1), selected.last().second.anchor)
            val rect = requireNotNull(fan.layoutForFan()).rows.getValue(3)
            val p = Point(rect.centerX.toInt(), rect.centerY.toInt())
            fan.dispatchEvent(MouseEvent(fan, MouseEvent.MOUSE_PRESSED, 0, 0, p.x, p.y, 1, false, MouseEvent.BUTTON1))
            assertEquals(3, fan.index)
            fan.dispatchEvent(MouseWheelEvent(fan, MouseEvent.MOUSE_WHEEL, 0, 0, p.x, p.y, 0,
                false, MouseWheelEvent.WHEEL_UNIT_SCROLL, 1, 1))
            assertEquals(4, fan.index)
            val g = BufferedImage(510, 420, BufferedImage.TYPE_INT_ARGB).createGraphics()
            try { fan.paint(g) } finally { g.dispose() }
            press("END")
            assertEquals(12, fan.index)
            press("RIGHT")
            assertEquals("b", selected.last().first)
            assertEquals(0, fan.index)
            press("LEFT")
            press("ESCAPE")
            assertFalse(fan.isVisible)
            assertSame(layout, diagram.layout)
            binding.close()
            assertTrue(fan.nodes.isEmpty())
        } finally { diagram.dispose() }
    }
}
