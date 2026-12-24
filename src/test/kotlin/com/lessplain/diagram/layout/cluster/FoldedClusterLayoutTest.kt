package com.lessplain.diagram.layout.cluster

import com.lessplain.diagram.UnderstandingDiagram
import com.lessplain.diagram.createUnderstandingDiagram
import com.lessplain.diagram.geometry.DiagramClusterText
import com.lessplain.diagram.geometry.DiagramTextMetrics
import com.lessplain.diagram.geometry.LayoutDirection
import com.lessplain.diagram.layout.layoutUnderstandingClusters
import com.lessplain.model.GraphEdge
import com.lessplain.model.GraphNode
import com.lessplain.model.UnderstandingGraph
import com.lessplain.model.UnderstandingRecord
import com.lessplain.model.graph.DiagramCluster
import java.awt.image.BufferedImage
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.swing.SwingUtilities
import kotlin.math.roundToInt
import kotlin.test.*
import org.junit.jupiter.api.Test

class FoldedClusterLayoutTest {
    private val graph = UnderstandingGraph(
        (0..7).map { GraphNode("n$it", "步骤 $it") },
        (0..6).map { GraphEdge("e$it", "n$it", "n${it + 1}", "call") },
    )
    private val groups = listOf(
        DiagramCluster("entry", "入口", setOf("n0")),
        DiagramCluster("work", "处理", (1..6).mapTo(linkedSetOf()) { "n$it" }),
        DiagramCluster("end", "结束", setOf("n7")),
    )

    @Test fun `short group titles fit next to the chevron and badge at overview zoom`() {
        val font = DiagramClusterText.titleFont
        val names = listOf("先认入口", "一张图的诞生", "从画布回到代码")
        for (zoom in listOf(0.5, 0.69, 1.0)) for (name in names) {
            val title = "课程  ›  $name"
            val width = (DiagramClusterText.summaryWidth(title, 4) * zoom).toInt()
            val size = minOf(font.size2D * zoom.toFloat().coerceAtLeast(0.84f), (56 * zoom).toInt() * 0.48f)
            val metrics = DiagramTextMetrics.metrics(font.deriveFont(size))
            val count = DiagramTextMetrics.metrics(font.deriveFont(java.awt.Font.PLAIN, size * 0.92f))
            val badge = maxOf(count.height + 4, count.stringWidth("4") + 12)
            val room = width - badge - 2 * (12 * zoom).roundToInt() - maxOf(21, (38 * zoom).roundToInt())
            assertEquals(name, DiagramTextMetrics.elide(DiagramClusterText.summaryTitle(title), room, metrics))
        }
    }

    @Test fun `compact group moves later stages and retains cross group endpoints in either direction`() {
        for (direction in LayoutDirection.entries) {
            val full = layoutUnderstandingClusters(graph, groups, direction)
            val compact = layoutUnderstandingClusters(graph, groups, direction, folded = setOf("work"))
            val old = full.clusters[1].bounds
            val summary = compact.clusters[1]
            assertTrue(summary.compact)
            assertTrue(summary.bounds.width < old.width && summary.bounds.height < old.height)
            assertEquals(groups[1].nodeIds, summary.nodeIds)
            assertTrue(summary.nodeIds.all { compact.nodes.getValue(it).bounds.isEmpty })
            assertEquals(listOf(graph.edges.first(), graph.edges.last()), compact.edges.map { it.edge })
            assertNotNull(compact.connections.getValue("e0").entry)
            assertNotNull(compact.connections.getValue("e6").exit)
            val expanding = com.lessplain.diagram.viewport.LayoutFrames(compact, full).at(0.5)
            val node = expanding.nodes.getValue("n3")
            assertEquals(0.5, node.reveal)
            assertEquals(full.nodes.getValue("n3").bounds.width / 2, node.bounds.width)
            assertTrue(expanding.clusters[1].bounds.contains(expanding.edgesById.getValue("e2").path.bounds2D.centerX,
                expanding.edgesById.getValue("e2").path.bounds2D.centerY))
            val before = full.clusters.last().bounds
            val after = compact.clusters.last().bounds
            if (direction == LayoutDirection.VERTICAL) {
                assertTrue(after.y < before.y && compact.bounds.height < full.bounds.height)
            } else assertTrue(after.x < before.x && compact.bounds.width < full.bounds.width)
            assertFalse(summary.bounds.intersects(after))
        }
    }

    @Test fun `fold all zoom and navigation reflow the live canvas and restore expanded geometry`() {
        val record = UnderstandingRecord("r", 1, null, null, "问题", "", null, graph, 0)
        lateinit var diagram: UnderstandingDiagram
        SwingUtilities.invokeAndWait {
            diagram = createUnderstandingDiagram(record, clusters = groups)
            diagram.setSize(720, 540)
            diagram.doLayout()
        }
        fun reflow(action: () -> Unit) {
            val ready = CountDownLatch(1)
            SwingUtilities.invokeAndWait {
                diagram.layers.layoutChanged = { ready.countDown() }
                action()
            }
            assertTrue(ready.await(15, TimeUnit.SECONDS), diagram.layoutFailure)
        }
        try {
            reflow { diagram.requestLayout() }
            val full = diagram.layout
            reflow { diagram.layers.fold("work") }
            assertTrue(diagram.clusters[1].compact)
            reflow { diagram.layers.foldAll() }
            assertTrue(diagram.clusters.all { it.compact })
            assertEquals(setOf("e0", "e6"), diagram.layout.connections.keys)
            SwingUtilities.invokeAndWait {
                val g = BufferedImage(720, 540, BufferedImage.TYPE_INT_ARGB).createGraphics()
                try { diagram.paint(g) } finally { g.dispose() }
            }
            reflow { diagram.layers.jump("n5") }
            assertFalse(diagram.clusters[1].compact)
            assertEquals("n5", diagram.currentNodeId)
            reflow { diagram.layers.expandAll() }
            assertEquals(full.nodes, diagram.layout.nodes)
            assertEquals(full.clusters, diagram.layout.clusters)
            reflow {
                diagram.zoom = 0.67
                diagram.layers.semanticZoom = true
            }
            assertTrue(diagram.clusters.all { it.compact })
            SwingUtilities.invokeAndWait {
                diagram.zoom = 0.75
                assertFalse(diagram.layoutBusy)
                assertEquals(3, diagram.layers.compactIds.size)
            }
            reflow { diagram.zoom = 0.81 }
            SwingUtilities.invokeAndWait {
                diagram.zoom = 0.75
                assertFalse(diagram.layoutBusy)
                assertTrue(diagram.layers.compactIds.isEmpty())
            }
            reflow { diagram.zoom = 0.45 }
            assertTrue(diagram.clusters.all { it.compact })
            reflow { diagram.zoom = 1.0 }
            assertEquals(full.clusters, diagram.layout.clusters)
        } finally { SwingUtilities.invokeAndWait { diagram.dispose() } }
    }
}
