package com.lessplain.diagram

import com.lessplain.core.navigation.StaticExplorer
import com.lessplain.diagram.geometry.LayoutDirection
import com.lessplain.diagram.layout.layoutUnderstandingGraph
import com.lessplain.diagram.layout.previewPositions
import com.lessplain.ide.canvas.GraphNodePosition
import com.lessplain.ide.source.anchor.SourceTextSnapshot
import com.lessplain.model.GraphEdge
import com.lessplain.model.GraphNode
import com.lessplain.model.SourceAnchor
import com.lessplain.model.UnderstandingGraph
import com.lessplain.storage.sha256
import java.nio.file.Files
import java.nio.file.Path
import kotlin.system.measureNanoTime
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.jupiter.api.Tag

/** 单独记录交互各阶段，不对机器耗时设断言。 */
@Tag("benchmark")
class InteractionBenchmarkTest {
    @Test fun `measure saved path preview and same document lookups`() {
        val graph = UnderstandingGraph(List(1000) { GraphNode("n$it", "读取 $it") },
            List(999) { GraphEdge("e$it", "n$it", "n${it + 1}", "call") })
        val path = graph.edges.map { it.id }
        val explorer = StaticExplorer(graph)
        val layout = layoutUnderstandingGraph(graph, LayoutDirection.VERTICAL)
        val pos = mapOf("n500" to GraphNodePosition(101.0, 67000.0))
        val code = (1..10000).joinToString("\n") { "val result$it = compute($it)" }
        val version = sha256(code)
        val anchors = (1..100).map { i ->
            val line = i * 100
            SourceAnchor("Project.kt", null, "compute($line)", version, line)
        }
        val report = buildString {
            fun sample(name: String, action: () -> Unit) {
                repeat(5) { action() }
                val times = List(30) { measureNanoTime(action) / 1e6 }.sorted()
                appendLine("$name medianMs=${(times[14] + times[15]) / 2} p95Ms=${times[28]}")
            }
            sample("restore999") { check(explorer.restorePath(path, "n999")) }
            sample("preview1000") { assertEquals(101.0, previewPositions(layout, pos).nodes.getValue("n500").bounds.x) }
            sample("resolve100") {
                val snapshot = SourceTextSnapshot(code)
                for (anchor in anchors) {
                    check(snapshot.locate(anchor, { null }) { emptyList() }.offset != null)
                }
            }
        }
        val output = Path.of("build", "reports", "interaction-benchmark.txt")
        Files.createDirectories(output.parent)
        Files.writeString(output, report)
        println(report)
    }
}
