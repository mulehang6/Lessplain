package com.lessplain.diagram.detail

import com.lessplain.core.graph.SourceNode
import com.lessplain.diagram.createUnderstandingDiagram
import com.lessplain.diagram.geometry.LayoutDirection
import com.lessplain.diagram.layout.layoutUnderstandingClusters
import com.lessplain.diagram.layout.layoutUnderstandingGraph
import com.lessplain.model.*
import com.lessplain.model.graph.DiagramCluster
import java.awt.Point
import java.awt.Rectangle
import java.awt.event.ActionEvent
import java.awt.event.MouseEvent
import java.awt.event.MouseWheelEvent
import java.awt.geom.Rectangle2D
import java.awt.image.BufferedImage
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.swing.KeyStroke
import javax.swing.SwingUtilities
import kotlin.test.*
import org.junit.jupiter.api.Test

class DetailFanTest {
    private fun anchor(i: Int) = SourceAnchor("src/A.kt", null, "call$i()", "hash", i + 1)
    private val graph = UnderstandingGraph(
        listOf(
            GraphNode("a", "第一个节点", anchor = anchor(0), evidenceIds = (0..11).map { "e$it" },
                detailFiles = listOf(
                    DetailFile("first", "第一篇", (0..11).map { DetailStep("s$it", "细节 $it", "说明 $it", "e$it") }),
                    DetailFile("other", "另一篇", listOf(DetailStep("s0", "回看入口", "同一位置的不同讲解"))),
                )),
            GraphNode("b", "第二个节点", anchor = anchor(12)),
            GraphNode("empty", "没有片段"),
        ),
        listOf(GraphEdge("edge", "a", "b", "call")),
        (11 downTo 0).map { Evidence("e$it", anchor(it), "细节 $it\n这里是完整说明", listOf(anchor(12))) },
    )

    @Test fun `only authored steps create branches and each file has its own order`() {
        graph.validate()
        val details = graph.nodeDetails()
        assertEquals(setOf("a"), details.keys)
        val pages = details.getValue("a")
        assertEquals(listOf("第一篇", "另一篇"), pages.map { it.title })
        assertEquals((0..11).map(::anchor), pages.first().steps.map { it.anchor })
        assertEquals(anchor(0), pages.last().steps.single().anchor)
        val node = graph.nodes.first()
        val legacy = graph.copy(nodes = listOf(node.copy(detailFiles = null, evidenceIds = listOf("e1"))))
        assertEquals("细节 1", legacy.nodeDetails().getValue("a").single().steps.single().title)
        val mapped = node.withMappedEvidence("copy") { "layer/$it" }
        assertEquals("layer/e1", mapped.detailFiles!!.first().steps[1].evidenceId)
        val file = node.detailFiles!!.first()
        for (invalid in listOf(file.copy(steps = emptyList()), file.copy(steps = file.steps + file.steps.first()),
            file.copy(steps = listOf(file.steps.first().copy(evidenceId = "missing"))))) {
            assertFailsWith<UnderstandingInputException> { node.copy(detailFiles = listOf(invalid)).validateDetailFiles() }
        }
    }

    @Test fun `narrow and scaled windows keep all targets inside and separate`() {
        val root = Rectangle2D.Double(400.0, 200.0, 220.0, 56.0)
        for (scale in listOf(1f, 1.5f, 2f)) {
            val size = DetailSize("a", 4, scale, root.width, root.height)
            for (i in 0..79) {
                val frame = size.layout(root, 80, i, true, true)
                assertTrue(i in frame.rows && frame.rows.size in 1..4)
                val targets = frame.controls.values + frame.rows.values + listOfNotNull(frame.heading, frame.counter)
                for ((n, rect) in targets.withIndex()) {
                    assertTrue(Rectangle(frame.area.width.toInt(), frame.area.height.toInt()).contains(rect), rect.toString())
                    assertTrue(targets.drop(n + 1).none(rect::intersects))
                }
                assertEquals(i > 0, "UP" in frame.controls)
                assertEquals(i < 79, "DOWN" in frame.controls)
            }
        }
    }

    @Test fun `a single branch leaves the real node and the space around it unpainted`() {
        val step = graph.nodeDetails().getValue("a").first().steps.first()
        for (direction in LayoutDirection.entries) {
            val before = layoutUnderstandingGraph(graph, direction).nodes.getValue("a").bounds
            val size = DetailSize("a", 1, 1f, before.width, before.height)
            val placed = layoutUnderstandingGraph(graph, direction, size)
            val root = placed.nodes.getValue("a").bounds
            assertEquals(before.width, root.width)
            assertEquals(before.height, root.height)
            val start = DoubleArray(6)
            placed.edges.single().path.getPathIterator(null).currentSegment(start)
            assertTrue(Rectangle2D.Double(root.x - 3, root.y - 3, root.width + 6, root.height + 6)
                .contains(start[0], start[1]), "$direction $root ${start.toList()}")
            val frame = size.layout(root, 1, 0, false, false)
            assertNull(frame.counter)
            assertEquals(frame.heading.x, frame.rows.getValue(0).x)
            assertEquals(4, frame.rows.getValue(0).y - frame.heading.maxY.toInt())
            assertEquals(setOf("ESCAPE"), frame.controls.keys)
            val row = frame.rows.getValue(0)
            assertTrue(row.maxX < frame.root.minX)
            assertEquals(row.centerY, frame.root.centerY, 1.0)
            val image = BufferedImage(frame.area.width.toInt(), frame.area.height.toInt(), BufferedImage.TYPE_INT_ARGB)
            val g = image.createGraphics()
            try {
                g.translate(-frame.area.x, -frame.area.y)
                FanContent("a", frame, "第一个节点", listOf(step), 0, null, 1f, 0).paint(g)
            } finally { g.dispose() }
            assertEquals(0, image.getRGB(frame.root.centerX.toInt(), frame.root.centerY.toInt()))
            val gap = (row.maxX + frame.root.minX).toInt() / 2
            assertEquals(0, image.getRGB(gap, 0))
            assertNotEquals(0, image.getRGB(gap, row.centerY.toInt()))
        }
    }

    @Test fun `opening a detail keeps the next step directly below the original node`() {
        val groups = listOf(DiagramCluster("entry", "比较入口", setOf("a", "b")),
            DiagramCluster("other", "其他", setOf("empty")))
        val before = layoutUnderstandingClusters(graph, groups).nodes.getValue("a").bounds
        for (rows in listOf(1, 4)) {
            val size = DetailSize("a", rows, 1.5f, before.width, before.height)
            val layout = layoutUnderstandingClusters(graph, groups, detail = size)
            val source = layout.nodes.getValue("a").bounds
            val target = layout.nodes.getValue("b").bounds
            assertEquals(source.centerX, target.centerX, 0.1)
            val line = layout.edges.single()
            assertEquals(target.minY, line.arrowY, 0.1)
            assertEquals(source.maxY, line.path.bounds2D.minY, 0.1)
            assertEquals(0.0, line.path.bounds2D.width, 0.1)
        }
    }

    @Test fun `transient incoming summary follows the rerouted edge during and after expansion`() {
        val flow = graph.copy(edges = listOf(GraphEdge("in", "b", "a", "call", summary = "插件的另一入口")))
        val groups = listOf(DiagramCluster("entry", "先认入口", setOf("a", "b")),
            DiagramCluster("rest", "其他", setOf("empty")))
        val before = layoutUnderstandingClusters(flow, groups)
        val root = before.nodes.getValue("a").bounds
        val size = DetailSize("a", 2, 1.5f, root.width, root.height)
        val after = layoutUnderstandingClusters(flow, groups, detail = size)
        val frames = com.lessplain.diagram.viewport.LayoutFrames(before, after)
        for (progress in listOf(0.0, 0.25, 0.5, 0.75, 1.0)) {
            val edge = frames.at(progress).edges.single()
            assertNull(edge.resolvedLabelBounds)
            val box = assertNotNull(edge.highlightedLabelBounds)
            assertTrue(edge.segments.any { java.awt.geom.Line2D.ptSegDist(it.x1, it.y1, it.x2, it.y2,
                box.centerX, box.centerY) < 0.01 })
        }
    }

    @Test fun `incoming arrows reach the node without passing through the branch column`() {
        val flow = graph.copy(edges = listOf(GraphEdge("incoming", "b", "a", "call")))
        for (direction in LayoutDirection.entries) {
            val before = layoutUnderstandingGraph(flow, direction).nodes.getValue("a").bounds
            val size = DetailSize("a", 4, 1f, before.width, before.height)
            val layout = layoutUnderstandingGraph(flow, direction, size)
            val root = layout.nodes.getValue("a").bounds
            val edge = layout.edges.single()
            val column = size.area(root).apply { width = size.extension - 1.0 }
            assertTrue(edge.segments.none { column.intersectsLine(it.x1, it.y1, it.x2, it.y2) },
                "$direction $column ${edge.segments}")
            assertTrue(Rectangle2D.Double(root.x - 4, root.y - 4, root.width + 8, root.height + 8)
                .contains(edge.arrowX, edge.arrowY), "$direction $root ${edge.arrowX} ${edge.arrowY}")
        }
    }

    @Test fun `detail glyph uses the book accent in the active theme`() {
        val icon = com.lessplain.diagram.render.GraphControlIcon(com.lessplain.diagram.render.GraphControlIconKind.DETAILS)
        val image = BufferedImage(icon.iconWidth, icon.iconHeight, BufferedImage.TYPE_INT_ARGB)
        val graphics = image.createGraphics()
        try { icon.paintIcon(null, graphics, 0, 0) } finally { graphics.dispose() }
        val accent = com.lessplain.ui.components.UnderstandingUiStyle.graphSelection.rgb
        assertTrue((0 until image.width).any { x -> (0 until image.height).any { y -> image.getRGB(x, y) == accent } })
    }

    @Test fun `opening expands the actual cluster and hit testing follows the camera`() {
        val record = UnderstandingRecord("r", 1, null, null, "问题", "", null, graph, 0)
        lateinit var diagram: com.lessplain.diagram.UnderstandingDiagram
        val selected = mutableListOf<Pair<String, NodeDetail>>()
        val released = mutableListOf<NodeDetail>()
        SwingUtilities.invokeAndWait {
            diagram = createUnderstandingDiagram(record, clusters = listOf(
                DiagramCluster("group", "原分组", setOf("a", "b")), DiagramCluster("other", "其他", setOf("empty")),
            ))
            diagram.setSize(720, 560)
            diagram.doLayout()
            diagram.details.bind({ SourceNode(record, it) }, { row, _ -> released += row }) { node, row -> selected += node.nodeId to row }
        }
        fun reflow(action: () -> Unit) {
            val ready = CountDownLatch(1)
            SwingUtilities.invokeAndWait {
                diagram.layers.layoutChanged = { ready.countDown() }
                action()
            }
            assertTrue(ready.await(15, TimeUnit.SECONDS), diagram.layoutFailure)
        }
        val fan = diagram.details
        fun press(key: String) {
            val action = diagram.inputMap.get(KeyStroke.getKeyStroke(key))
            diagram.actionMap[action].actionPerformed(ActionEvent(diagram, 0, key))
        }
        try {
            reflow { diagram.requestLayout() }
            val original = diagram.layout
            val center = diagram.center
            val zoom = diagram.zoom
            val down = diagram.inputMap.get(KeyStroke.getKeyStroke("DOWN"))
            reflow {
                fan.open("empty")
                assertNull(fan.node)
                fan.open("a")
            }
            SwingUtilities.invokeAndWait {
                val expanded = diagram.layout
                assertEquals(original.nodes.keys, expanded.nodes.keys)
                assertEquals(original.edges.map { it.edge }, expanded.edges.map { it.edge })
                val group = expanded.clusters.single { it.id == "group" }
                val b = expanded.nodes.getValue("a").bounds
                assertTrue(group.bounds.contains(b))
                assertTrue(group.bounds.height > original.clusters.single { it.id == "group" }.bounds.height)
                assertFalse(b.intersects(expanded.nodes.getValue("b").bounds))
                assertFalse(group.bounds.intersects(expanded.clusters.single { it.id == "other" }.bounds))
                assertFalse(fan.scroll(Point(1, 1), 1))
                press("UP")
                assertEquals(1, selected.size)
                press("DOWN")
                assertEquals(anchor(1), selected.last().second.anchor)
                val frame = requireNotNull(fan.content()).layout
                assertTrue(group.bounds.contains(frame.area))
                assertEquals("第一篇", fan.content()?.heading)
                assertEquals("1/2", fan.content()?.pageNumber)
                assertNotNull(frame.counter)
                assertEquals(frame.rows.getValue(0).x, frame.heading.x)
                assertEquals(original.nodes.getValue("a").bounds.width, b.width)
                assertEquals(original.nodes.getValue("a").bounds.height, b.height)
                val rect = frame.rows.getValue(3)
                val p = Point((diagram.width / 2 + (frame.area.x + rect.centerX - diagram.centerX) * diagram.zoom).toInt(),
                    (diagram.height / 2 + (frame.area.y + rect.centerY - diagram.centerY) * diagram.zoom).toInt())
                for (type in listOf(MouseEvent.MOUSE_PRESSED, MouseEvent.MOUSE_RELEASED)) {
                    diagram.dispatchEvent(MouseEvent(diagram, type, 0, 0, p.x, p.y, 1, false, MouseEvent.BUTTON1))
                }
                assertEquals(3, fan.index)
                diagram.dispatchEvent(MouseWheelEvent(diagram, MouseEvent.MOUSE_WHEEL, 0, 0, p.x, p.y, 0,
                    false, MouseWheelEvent.WHEEL_UNIT_SCROLL, 1, 1))
                assertEquals(4, fan.index)
                val g = BufferedImage(720, 560, BufferedImage.TYPE_INT_ARGB).createGraphics()
                try { diagram.paint(g) } finally { g.dispose() }
                press("END")
                assertEquals(11, fan.index)
                val old = selected.last().second
                fan.moveTopic(old, 1)
                assertEquals("a", selected.last().first)
                assertEquals(1, fan.fileIndex)
                assertEquals("另一篇", selected.last().second.context.fileTitle)
                assertEquals(0, fan.index)
                fan.moveTopic(old, -1)
                fan.closeReading(old)
                assertEquals(1, fan.fileIndex)
                fan.moveTopic(selected.last().second, -1)
                assertEquals(0, fan.fileIndex)
                assertTrue(fan.openFromSource("a"))
                fan.moveStep(old, -1)
                assertEquals(11, fan.index)
                fan.moveStep(selected.last().second, -1)
                assertEquals(10, fan.index)
                assertSame(expanded, diagram.layout)
            }
            reflow { press("ESCAPE") }
            SwingUtilities.invokeAndWait {
                assertSame(selected.last().second, released.single())
                assertNull(fan.node)
                assertEquals(down, diagram.inputMap.get(KeyStroke.getKeyStroke("DOWN")))
                assertEquals(original.nodes, diagram.layout.nodes)
                assertEquals(center, diagram.center)
                assertEquals(zoom, diagram.zoom)
            }
            reflow { diagram.layers.fold("group") }
            assertTrue(diagram.layout.nodes.getValue("a").bounds.isEmpty)
            val opened = CountDownLatch(1)
            SwingUtilities.invokeAndWait {
                diagram.layers.layoutChanged = { if (fan.content() != null) opened.countDown() }
                assertTrue(fan.openFromSource("a"))
            }
            assertTrue(opened.await(15, TimeUnit.SECONDS), diagram.layoutFailure)
            assertEquals("a", fan.node)
            assertTrue(diagram.layers.folded.isEmpty())
            assertFalse(diagram.layout.nodes.getValue("a").bounds.isEmpty)
        } finally { SwingUtilities.invokeAndWait { diagram.dispose() } }
    }
}
