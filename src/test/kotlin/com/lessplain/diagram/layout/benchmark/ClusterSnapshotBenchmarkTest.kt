package com.lessplain.diagram.layout.benchmark

import com.lessplain.diagram.geometry.DiagramTextMetrics
import com.lessplain.diagram.geometry.LayoutDirection
import com.lessplain.diagram.geometry.UnderstandingGraphLayout
import com.lessplain.diagram.layout.cache.ClusterLayoutSnapshots
import com.lessplain.diagram.layout.cache.PreparedClusterLayout
import com.lessplain.diagram.layout.cache.rootClusters
import com.lessplain.diagram.layout.cache.snapshotFixture
import com.lessplain.diagram.layout.layoutUnderstandingClusters
import com.lessplain.diagram.layout.prepareForDisplay
import java.nio.file.Files
import java.nio.file.Path
import kotlin.system.measureNanoTime
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/** 两种入口分别在新进程运行。首次运行只生成快照，复测明确报告是否命中。 */
@Tag("benchmark")
class ClusterSnapshotBenchmarkTest {
    @Test fun afterRestart() = measure(false)
    @Test fun afterRestartWithFonts() = measure(true)

    private fun measure(fontsReady: Boolean) {
        val directory = Path.of("build", "reports", "snapshot-cache")
        val record = snapshotFixture()
        val reloaded = snapshotFixture()
        val direction = LayoutDirection.HORIZONTAL
        var solves = 0
        val snapshots = ClusterLayoutSnapshots(directory)
        val prepared = PreparedClusterLayout { input, axis ->
            snapshots.layout(input, axis) {
                solves++
                layoutUnderstandingClusters(input.graph, input.rootClusters(), axis)
            }
        }
        val setup = if (fontsReady) measureNanoTime { DiagramTextMetrics.prepare() } else 0L
        lateinit var layout: UnderstandingGraphLayout
        val first = measureNanoTime { layout = requireNotNull(prepared.lookup(record, direction, create = true)) }
        assertEquals(record.graph.edges.size, layout.edges.size)
        assertTrue(layout.crossings.size <= 18)
        val reopened = measureNanoTime { check(layout === prepared.lookup(reloaded, direction, create = true)) }
        val reloads = List(15) {
            measureNanoTime {
                val restored = snapshots.layout(reloaded, direction) { error("快照未命中") }.prepareForDisplay()
                check(restored.crossings == layout.crossings)
            } / 1e6
        }.sorted()
        val report = "fontsReady=$fontsReady solves=$solves setupMs=${setup / 1e6} firstMs=${first / 1e6} " +
            "reopenMs=${reopened / 1e6} reloadMedianMs=${reloads[7]} reloadMaxMs=${reloads.last()}"
        Files.writeString(directory.parent.resolve("cluster-snapshot-$fontsReady.txt"), report + "\n")
        println(report)
    }
}
