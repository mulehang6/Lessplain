package com.lessplain.diagram.layout

import com.lessplain.diagram.geometry.LayoutDirection
import com.lessplain.diagram.geometry.UnderstandingGraphLayout
import java.awt.geom.Rectangle2D
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 字体重新测量与后台布局交错时，过期结果不能覆盖新请求或污染其缓存。 */
class DiagramLayoutCoordinatorTest {
    @Test fun `measurement change discards a running layout and its late cache entry`() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val completed = CountDownLatch(1)
        val computations = AtomicInteger()
        val observed = AtomicReference<Result<UnderstandingGraphLayout>>()
        val coordinator = DiagramLayoutCoordinator(
            compute = {
                val number = computations.incrementAndGet()
                if (number == 1) {
                    started.countDown()
                    check(release.await(10, TimeUnit.SECONDS)) { "等待重测请求超时" }
                }
                UnderstandingGraphLayout(emptyMap(), emptyList(), Rectangle2D.Double(0.0, 0.0, number.toDouble(), 1.0))
            },
            onResult = { _, result ->
                observed.set(result)
                completed.countDown()
            },
        )
        try {
            SwingUtilities.invokeAndWait { coordinator.request(LayoutView(LayoutDirection.VERTICAL)) }
            assertTrue(started.await(10, TimeUnit.SECONDS))
            SwingUtilities.invokeAndWait {
                coordinator.invalidateMeasurements()
                coordinator.request(LayoutView(LayoutDirection.VERTICAL))
            }
            release.countDown()
            assertTrue(completed.await(10, TimeUnit.SECONDS))
            assertEquals(2, computations.get())
            assertEquals(2.0, observed.get().getOrThrow().bounds.width)
        } finally {
            release.countDown()
            SwingUtilities.invokeAndWait { coordinator.close() }
        }
    }

    @Test fun `returning to the original layout reuses geometry until measurements change`() {
        val views = java.util.concurrent.LinkedBlockingQueue<UnderstandingGraphLayout>()
        val calls = AtomicInteger()
        val coordinator = DiagramLayoutCoordinator(
            compute = {
                check(!SwingUtilities.isEventDispatchThread())
                calls.incrementAndGet()
                UnderstandingGraphLayout(emptyMap(), emptyList(), Rectangle2D.Double())
            },
            onResult = { _, result -> views.offer(result.getOrThrow()) },
        )
        fun request(view: LayoutView): UnderstandingGraphLayout {
            SwingUtilities.invokeAndWait { coordinator.request(view) }
            return checkNotNull(views.poll(5, TimeUnit.SECONDS))
        }
        try {
            val base = LayoutView(LayoutDirection.VERTICAL)
            val original = request(base)
            request(base.copy(folded = setOf("first")))
            request(base.copy(expansion = com.lessplain.diagram.detail.DetailSize("a", 2, 1f, 220.0, 56.0)))
            request(base.copy(groups = listOf(com.lessplain.model.graph.DiagramCluster("first", "文件", setOf("a")))))
            assertTrue(request(base) === original)
            assertEquals(4, calls.get())
            SwingUtilities.invokeAndWait { coordinator.invalidateMeasurements() }
            assertTrue(request(base) !== original)
            assertEquals(5, calls.get())
        } finally {
            SwingUtilities.invokeAndWait { coordinator.close() }
        }
    }

    @Test fun `cached base view is delivered while an obsolete fold is still computing`() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val seen = java.util.concurrent.LinkedBlockingQueue<UnderstandingGraphLayout>()
        val coordinator = DiagramLayoutCoordinator(
            compute = { view ->
                if (view.folded.isNotEmpty()) {
                    started.countDown()
                    check(release.await(15, TimeUnit.SECONDS))
                }
                UnderstandingGraphLayout(emptyMap(), emptyList(), Rectangle2D.Double())
            },
            onResult = { _, result -> seen.add(result.getOrThrow()) },
        )
        val base = LayoutView(LayoutDirection.VERTICAL)
        try {
            SwingUtilities.invokeAndWait { coordinator.request(base) }
            val original = checkNotNull(seen.poll(5, TimeUnit.SECONDS))
            SwingUtilities.invokeAndWait { coordinator.request(base.copy(folded = setOf("slow"))) }
            assertTrue(started.await(5, TimeUnit.SECONDS))
            SwingUtilities.invokeAndWait {
                coordinator.request(base.copy(folded = setOf("superseded")))
                coordinator.request(base)
            }
            assertTrue(original === seen.poll(5, TimeUnit.SECONDS))
            SwingUtilities.invokeAndWait { check(!coordinator.busy) }
            release.countDown()
            SwingUtilities.invokeAndWait { coordinator.request(base.copy(direction = LayoutDirection.HORIZONTAL)) }
            checkNotNull(seen.poll(5, TimeUnit.SECONDS))
            SwingUtilities.invokeAndWait { check(!coordinator.busy && seen.isEmpty()) }
        } finally {
            release.countDown()
            SwingUtilities.invokeAndWait { coordinator.close() }
        }
    }
}
