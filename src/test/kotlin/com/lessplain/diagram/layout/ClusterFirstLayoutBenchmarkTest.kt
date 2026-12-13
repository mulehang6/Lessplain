package com.lessplain.diagram.layout

import com.lessplain.diagram.geometry.LayoutDirection
import java.lang.management.ManagementFactory
import java.nio.file.Files
import java.nio.file.Path
import kotlin.system.measureNanoTime
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/** 两个入口分别用 --tests 单独运行，避免同一测试进程复用已经加载的布局引擎。 */
@Tag("benchmark")
class ClusterFirstLayoutBenchmarkTest {
    @Test fun directOpen() = measure("direct", prepare = false)

    @Test fun openFromHistory() = measure("history", prepare = true)

    private fun measure(mode: String, prepare: Boolean) {
        val (graph, groups) = groupedFlowFixture("paid-article-clusters")
        val memory = (ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean)
            ?.takeIf { it.isThreadAllocatedMemorySupported && it.isThreadAllocatedMemoryEnabled }
        val setup = if (prepare) measureNanoTime { ElkGraphLayoutAdapter.prepareIfIdle() } else 0L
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
