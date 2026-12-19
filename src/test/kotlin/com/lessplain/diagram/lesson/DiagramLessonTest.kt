package com.lessplain.diagram.lesson

import com.lessplain.diagram.UnderstandingDiagram
import com.lessplain.diagram.interaction.LayoutFrames
import com.lessplain.diagram.interaction.focusCluster
import com.lessplain.diagram.layout.layoutUnderstandingClusters
import com.lessplain.diagram.paintDiagram
import com.lessplain.model.*
import com.lessplain.storage.TutorialReferenceKind
import java.awt.Point
import java.awt.image.BufferedImage
import javax.swing.SwingUtilities
import kotlin.math.roundToInt
import kotlin.test.*
import org.junit.jupiter.api.Test

class DiagramLessonTest {
    private val graph = UnderstandingGraph(
        listOf(GraphNode("a", "读取补丁"), GraphNode("b", "定位节点")),
        listOf(GraphEdge("flow", "a", "b", "control_flow")),
    )
    private val groups = listOf(DiagramCluster("first", "读取", setOf("a")), DiagramCluster("last", "归属", setOf("b")))
    private val rows = listOf(
        OutlineRow("dir", "读取", 0, TutorialReferenceKind.FOLDER, emptyList()),
        OutlineRow("file", "补丁", 1, TutorialReferenceKind.FILE, listOf("dir")),
        OutlineRow("step", "去掉上下文", 2, TutorialReferenceKind.STEP, listOf("dir", "file"), ReadingPoint("file", "1"), 1),
    )

    @Test fun tutorialUsesOneNodeAndEveryVisibleRowHasAMatchingHitArea() {
        val regular = layoutUnderstandingClusters(graph, groups)
        SwingUtilities.invokeAndWait {
            val record = UnderstandingRecord("lesson", 1, null, null, "读取", "", null, graph, 0)
            val diagram = UnderstandingDiagram(record, null)
            try {
                diagram.layout = regular
                val lessons = diagram.lessons
                lessons.linked = setOf("a")
                lessons.activate = {}
                lessons.display("a", LinkedOutline(rows, rows.last().point))
                val size = assertNotNull(lessons.size)
                val expanded = layoutUnderstandingClusters(graph, groups, lesson = size)
                val original = regular.nodes.getValue("a").bounds
                val bounds = expanded.nodes.getValue("a").bounds
                assertEquals(regular.nodes.keys, expanded.nodes.keys)
                assertEquals(regular.clusters.map { it.id }, expanded.clusters.map { it.id })
                assertTrue(expanded.clusters.first { it.id == "first" }.bounds.contains(bounds))
                assertFalse(expanded.nodes.getValue("b").bounds.intersects(bounds))
                assertEquals(original.height + size.height, bounds.height, 0.01)
                val frames = LayoutFrames(regular, expanded)
                assertSame(regular, frames.at(0.0))
                assertSame(expanded, frames.at(1.0))
                val midpoint = frames.at(0.5)
                assertEquals(original.height + size.height / 2, midpoint.nodes.getValue("a").bounds.height, 0.01)
                assertEquals("flow", midpoint.edges.single().edge.id)
                diagram.setSize(900, 600)
                val image = BufferedImage(900, 600, BufferedImage.TYPE_INT_ARGB)
                for (layout in listOf(regular, midpoint, expanded)) {
                    diagram.layout = layout
                    val rect = layout.nodes.getValue("a").bounds
                    diagram.centerX = rect.centerX
                    diagram.centerY = rect.centerY
                    for (scale in listOf(0.75, 1.0, 1.5)) {
                        diagram.zoom = scale
                        val g = image.createGraphics()
                        try { diagram.paintDiagram(g, 0f) } finally { g.dispose() }
                        fun point(x: Double, y: Double) = Point(
                            (450 + scale * (x - rect.centerX)).roundToInt(),
                            (300 + scale * (y - rect.centerY)).roundToInt(),
                        )
                        assertNull(lessons.hit(point(rect.centerX, rect.y + 18)))
                        assertEquals(LessonHit("a"), lessons.hit(point(rect.maxX - 38, rect.y)))
                        rows.forEachIndexed { index, row ->
                            val y = rect.y + original.height + 7 + (index + 0.5) * (size.height - 14) / rows.size
                            val hit = lessons.hit(point(rect.centerX, y))
                            if (y > rect.maxY) assertNull(hit)
                            else if (y < rect.maxY - 1) assertEquals(row, hit?.row)
                        }
                    }
                }
                diagram.layers.fold("last")
                diagram.layers.unfold("last")
                diagram.focusCluster("last")
                assertEquals("b", diagram.currentNodeId)
                assertEquals(expanded.nodes.getValue("b").bounds.centerY, diagram.centerY)
                diagram.layers.fold("first")
                diagram.layers.expandAll()
                assertTrue(diagram.layers.folded.isEmpty())
                lessons.display(null, null)
                assertNull(lessons.size)
            } finally {
                diagram.dispose()
            }
        }
    }

    @Test fun pendingQuestionIsVisibleButSkippedByReadingNavigation() {
        val pending = rows.last().copy(key = "pending", point = ReadingPoint("file", "answer:q"), readable = false)
        val tree = LinkedOutline(rows + pending, pending.point)
        assertTrue(pending in tree.visible)
        assertNull(tree.selected)
        assertEquals(listOf(rows.last().point), tree.route)
    }
}
