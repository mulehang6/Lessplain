package com.lessplain.diagram.layout.cache

import com.lessplain.diagram.geometry.LayoutDirection.HORIZONTAL
import com.lessplain.diagram.geometry.LayoutDirection.VERTICAL
import com.lessplain.diagram.geometry.UnderstandingGraphLayout
import com.lessplain.ide.canvas.GraphLayoutPreference
import com.lessplain.model.GraphNode
import com.lessplain.model.UnderstandingGraph
import com.lessplain.model.UnderstandingRecord
import com.lessplain.model.graph.GraphCluster
import java.awt.Font
import java.awt.geom.Rectangle2D
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.*
import org.junit.jupiter.api.Test

class PreparedClusterLayoutTest {
    private val graph = UnderstandingGraph(listOf(GraphNode("n", "支付")), emptyList(),
        clusters = listOf(GraphCluster("g", "支付", listOf("n"), listOf("结账"))))
    private val record = UnderstandingRecord("r", 1, null, null, "问题", "回答", null, graph, 1)
    private val geometry = UnderstandingGraphLayout(emptyMap(), emptyList(), Rectangle2D.Double())
    private var calls = 0
    private var font = Font("Dialog", Font.PLAIN, 12)
    private val pending = PreparedClusterLayout({ font }) { _, _ -> calls++; geometry }

    @Test fun useTheSameWidthRuleAsTheCanvasAndKeepNestedTitles() {
        assertEquals(VERTICAL, GraphLayoutPreference.AUTO.directionFor(799))
        assertEquals(HORIZONTAL, GraphLayoutPreference.AUTO.directionFor(800))
        assertEquals(HORIZONTAL, GraphLayoutPreference.HORIZONTAL.directionFor(300))
        assertEquals(VERTICAL, GraphLayoutPreference.VERTICAL.directionFor(1200))
        assertEquals("结账  ›  支付", record.rootClusters().single().title)
        assertNull(pending.offer(record.copy(parentId = "parent"), VERTICAL))
        assertNull(pending.offer(record.copy(graph = graph.copy(clusters = emptyList())), VERTICAL))
    }

    @Test fun backgroundSharesReadOnlyLayoutOnlyWithMatchingCanvases() {
        val prepare = assertNotNull(pending.offer(record, HORIZONTAL))
        assertNull(pending.offer(record.copy(), HORIZONTAL))
        prepare()
        assertNull(pending.lookup(record.copy(id = "other"), HORIZONTAL))
        assertNull(pending.lookup(record.copy(revision = 2), HORIZONTAL))
        assertNull(pending.lookup(record.copy(graph = graph.copy(edges = emptyList(), nodes = emptyList())), HORIZONTAL))
        assertNull(pending.lookup(record, VERTICAL))
        assertSame(geometry, pending.lookup(record.copy(graph = graph.copy()), HORIZONTAL))
        assertSame(geometry, pending.lookup(record, HORIZONTAL))
        assertEquals(1, calls)
        pending.clear(setOf(record.id))
        assertNull(pending.lookup(record, HORIZONTAL))
    }

    @Test fun openingBeforeTheBackgroundTaskStartsDoesNotComputeTwice() {
        val prepare = assertNotNull(pending.offer(record, VERTICAL))
        assertSame(geometry, pending.lookup(record, VERTICAL))
        prepare()
        assertEquals(1, calls)
    }

    @Test fun openingDuringPreparationJoinsTheSameTask() {
        val started = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val shared = PreparedClusterLayout({ font }) { _, _ ->
            calls++
            started.countDown()
            check(resume.await(10, TimeUnit.SECONDS))
            geometry
        }
        val task = assertNotNull(shared.offer(record, VERTICAL))
        val worker = thread(block = task)
        try {
            assertTrue(started.await(10, TimeUnit.SECONDS))
            val opener = java.util.concurrent.FutureTask { shared.lookup(record, VERTICAL) }
            thread { opener.run() }
            resume.countDown()
            assertSame(geometry, opener.get(10, TimeUnit.SECONDS))
            assertEquals(1, calls)
        } finally {
            resume.countDown()
            worker.join(10000)
        }
    }

    @Test fun replacedDeletedAndClosedTasksDoNotStart() {
        val old = assertNotNull(pending.offer(record, VERTICAL))
        val newer = assertNotNull(pending.offer(record.copy(revision = 2), VERTICAL))
        old()
        pending.clear(setOf(record.id))
        newer()
        val last = assertNotNull(pending.offer(record, HORIZONTAL))
        pending.clear()
        last()
        assertNull(pending.lookup(record, HORIZONTAL))
        assertEquals(0, calls)
    }

    @Test fun fontChangesAndFailedPreparationFallBackToOrdinaryLayout() {
        assertNotNull(pending.offer(record, HORIZONTAL)).invoke()
        font = font.deriveFont(19f)
        assertNull(pending.lookup(record, HORIZONTAL))
        val failed = PreparedClusterLayout({ font }) { _, _ -> error("failed") }
        assertNotNull(failed.offer(record, HORIZONTAL)).invoke()
        assertNull(failed.lookup(record, HORIZONTAL))
    }

    @Test fun directOpenRetainsBothDirectionsAcrossOtherGraphsAndEvictsLeastRecentlyUsed() {
        fun open(id: String, horizontal: Boolean = false) =
            pending.lookup(record.copy(id = id), if (horizontal) HORIZONTAL else VERTICAL, create = true)
        assertSame(geometry, open("a"))
        open("a", true)
        open("b")
        open("c")
        open("a")
        open("d")
        assertEquals(5, calls)
        assertSame(geometry, pending.lookup(record.copy(id = "a"), VERTICAL))
        assertNull(pending.lookup(record.copy(id = "a"), HORIZONTAL))
        pending.clear(setOf("b"))
        assertNull(pending.lookup(record.copy(id = "b"), VERTICAL))
        assertSame(geometry, pending.lookup(record.copy(id = "c"), VERTICAL))
    }

    @Test fun ungroupedCanvasKeepsItsOriginalLayoutAcrossWindows() {
        val original = record.copy(graph = graph.copy(clusters = emptyList()))
        val cache = PreparedClusterLayout()
        val first = assertNotNull(cache.lookup(original, HORIZONTAL, create = true))
        assertTrue(first.clusters.isEmpty())
        assertEquals(setOf("n"), first.nodes.keys)
        assertSame(first, cache.lookup(original, HORIZONTAL, create = true))
    }
}
