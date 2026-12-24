package com.lessplain.diagram.layout.benchmark

import com.lessplain.diagram.geometry.DiagramTextMetrics
import com.lessplain.diagram.geometry.LayoutDirection
import com.lessplain.diagram.layout.cache.PreparedClusterLayout
import com.lessplain.diagram.layout.layoutUnderstandingClusters
import com.lessplain.model.UnderstandingRecord
import com.lessplain.model.graph.GraphCluster
import java.lang.management.ManagementFactory
import java.nio.file.Files
import java.nio.file.Path
import kotlin.system.measureNanoTime
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/** 各入口分别用 --tests 单独运行，避免同一测试进程复用已经加载的布局引擎。 */
@Tag("benchmark")
class ClusterFirstLayoutBenchmarkTest {
    @Test fun directOpen() = measure("direct", prepare = false)

    @Test fun fontsReady() = measure("fonts", prepare = true)

    /** 预排工作、拿到已排几何的时间分开记录，不能把命中时间当成排版时间。 */
    @Test fun openFromHistory() {
        val (graph, groups) = groupedFlowFixture("paid-article-clusters")
        val grouped = graph.copy(clusters = groups.map { GraphCluster(it.id, it.title, it.nodeIds.toList()) })
        val record = UnderstandingRecord("paid", 1, null, null, "付费文章", "", null, grouped, 0)
        val prepared = PreparedClusterLayout()
        val direction = LayoutDirection.HORIZONTAL
        val (reloaded, _) = groupedFlowFixture("paid-article-clusters")
        val opened = record.copy(graph = reloaded.copy(clusters = grouped.clusters))
        val setup = measureNanoTime { requireNotNull(prepared.offer(record, direction)).invoke() }
        val start = System.nanoTime()
        val layout = requireNotNull(prepared.lookup(opened, direction))
        val crossings = layout.crossings.size
        val elapsed = System.nanoTime() - start
        assertEquals(graph.edges.size, layout.edges.size)
        assertTrue(crossings <= 18)
        val reopen = measureNanoTime { check(layout === prepared.lookup(opened, direction)) }
        val report = "mode=history prepareMs=${setup / 1e6} handoffMs=${elapsed / 1e6} " +
            "reopenMs=${reopen / 1e6} crossings=$crossings"
        val output = Path.of("build", "reports", "cluster-first-history.txt")
        Files.createDirectories(output.parent)
        Files.writeString(output, report + "\n")
        println(report)
    }

    private fun measure(mode: String, prepare: Boolean) {
        val (graph, groups) = groupedFlowFixture("paid-article-clusters")
        val memory = (ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean)
            ?.takeIf { it.isThreadAllocatedMemorySupported && it.isThreadAllocatedMemoryEnabled }
        val setup = if (prepare) measureNanoTime { DiagramTextMetrics.prepare() } else 0L
        val samples = ArrayList<Double>()
        val allocations = ArrayList<Long>()
        repeat(6) {
            val bytes = memory?.currentThreadAllocatedBytes
            val start = System.nanoTime()
            val layout = layoutUnderstandingClusters(graph, groups, LayoutDirection.HORIZONTAL)
            val crossings = layout.crossings.size
            samples.add((System.nanoTime() - start) / 1e6)
            if (bytes != null) allocations.add(memory.currentThreadAllocatedBytes - bytes)
            assertEquals(graph.edges.size, layout.edges.size)
            assertTrue(crossings <= 18, "crossings=$crossings")
        }
        val report = "mode=$mode initMs=${setup / 1e6} firstMs=${samples.first()} " +
            "repeatMedianMs=${samples.drop(1).sorted()[2]} samplesMs=$samples allocatedBytes=$allocations"
        val output = Path.of("build", "reports", "cluster-first-$mode.txt")
        Files.createDirectories(output.parent)
        Files.writeString(output, report + "\n")
        println(report)
    }
}
