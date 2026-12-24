package com.lessplain.diagram.layout.benchmark

import com.lessplain.diagram.geometry.LayoutDirection
import com.lessplain.diagram.geometry.UnderstandingGraphLayout
import com.lessplain.diagram.layout.layoutUnderstandingClusters
import com.lessplain.diagram.layout.layoutUnderstandingGraph
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/** 记录普通图和内部流程分组的几何及耗时，不使用脆弱的实际耗时断言。 */
@Tag("benchmark")
class ClusterLayoutBenchmarkTest {
    @Test
    fun `measure real grouped flows in both directions`() {
        val report = buildString {
            for (fixture in listOf("article-publish-clusters", "paid-article-clusters")) {
                val (graph, groups) = groupedFlowFixture(fixture)
                appendLine("$fixture nodes=${graph.nodes.size} edges=${graph.edges.size} groups=${groups.size}")
                for (direction in LayoutDirection.entries) {
                    layoutUnderstandingClusters(graph, groups, direction = direction)
                    val times = mutableListOf<Double>()
                    lateinit var layout: UnderstandingGraphLayout
                    repeat(3) {
                        val start = System.nanoTime()
                        layout = layoutUnderstandingClusters(graph, groups, direction = direction)
                        times += (System.nanoTime() - start) / 1_000_000.0
                    }
                    appendLine("$direction medianMs=${times.sorted()[1]} width=${layout.bounds.width} height=${layout.bounds.height}")
                    layout.clusters.forEach { appendLine("  ${it.id}: ${it.bounds.width}x${it.bounds.height}") }
                    layoutUnderstandingGraph(graph, direction)
                    val ordinaryTimes = mutableListOf<Double>()
                    lateinit var plain: UnderstandingGraphLayout
                    repeat(3) {
                        val start = System.nanoTime()
                        plain = layoutUnderstandingGraph(graph, direction)
                        ordinaryTimes += (System.nanoTime() - start) / 1_000_000.0
                    }
                    appendLine("ordinary $direction medianMs=${ordinaryTimes.sorted()[1]} width=${plain.bounds.width} height=${plain.bounds.height}")
                    val semantic = semanticSampleFixture(fixture)
                    layoutUnderstandingGraph(semantic, direction)
                    val semanticTimes = mutableListOf<Double>()
                    repeat(3) {
                        val start = System.nanoTime()
                        plain = layoutUnderstandingGraph(semantic, direction)
                        semanticTimes += (System.nanoTime() - start) / 1_000_000.0
                    }
                    appendLine("semantic $direction medianMs=${semanticTimes.sorted()[1]} width=${plain.bounds.width} height=${plain.bounds.height}")
                }
            }
        }
        val output = Path.of("build", "reports", "cluster-layout-benchmark.txt")
        Files.createDirectories(output.parent)
        Files.writeString(output, report)
        println(report)
    }
}
