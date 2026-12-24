package com.lessplain.diagram.layout.cache

import com.lessplain.diagram.geometry.LayoutDirection
import com.lessplain.diagram.geometry.UnderstandingGraphLayout
import com.lessplain.diagram.layout.benchmark.groupedFlowFixture
import com.lessplain.model.UnderstandingRecord
import com.lessplain.model.graph.GraphCluster
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class ClusterLayoutSnapshotsTest {
    @TempDir lateinit var directory: Path
    private val direction = LayoutDirection.HORIZONTAL
    private val record = snapshotFixture()

    @Test fun snapshotRestoresExactPathsWithCurrentEvidenceAndNoSourceText() {
        val first = ClusterLayoutSnapshots(directory).layout(record, direction)
        val new = record.copy(revision = 2, graph = record.graph.copy(
            nodes = record.graph.nodes.map { it.copy(evidenceIds = listOf("current")) },
            edges = record.graph.edges.map { it.copy(coverage = "current") },
        ))
        val loaded = ClusterLayoutSnapshots(directory).layout(new, direction) { error("重复求解") }
        assertEquals(first.bounds, loaded.bounds)
        assertEquals(first.clusters, loaded.clusters)
        assertEquals(first.crossings, loaded.crossings)
        assertEquals(first.nodes.values.map { it.bounds }, loaded.nodes.values.map { it.bounds })
        assertEquals(first.edges.map { it.segments }, loaded.edges.map { it.segments })
        assertEquals(first.edges.map { it.resolvedLabelBounds }, loaded.edges.map { it.resolvedLabelBounds })
        assertEquals(first.edges.map { it.arrowPath.bounds2D }, loaded.edges.map { it.arrowPath.bounds2D })
        assertEquals(new.graph.nodes, loaded.nodes.values.map { it.node })
        assertEquals(new.graph.edges, loaded.edges.map { it.edge })
        val bytes = Files.readAllBytes(directory.toFile().listFiles()!!.single().toPath())
        assertFalse(String(bytes).contains(record.graph.nodes.first().label))
    }

    @Test fun invalidAndUnwritableCacheIsOptional() {
        val cache = ClusterLayoutSnapshots(directory)
        val reference = cache.layout(record, direction)
        val path = directory.toFile().listFiles()!!.single().toPath()
        var calls = 0
        fun rebuild(): UnderstandingGraphLayout { calls++; return reference }
        val corrupt = Files.readAllBytes(path)
        corrupt[50] = corrupt[50].inc()
        Files.write(path, corrupt)
        cache.layout(record, direction, ::rebuild)
        cache.layout(record, direction, ::rebuild)
        assertEquals(1, calls)
        Files.write(path, byteArrayOf(0))
        cache.layout(record, direction, ::rebuild)
        assertEquals(2, calls)
        // 用常规文件作为父目录，模拟目录不可用。
        assertSame(reference, ClusterLayoutSnapshots(path).layout(record, direction, ::rebuild))
        assertEquals(3, calls)
    }

    @Test fun changedFontRequiresMeasurementEvenWhenAllTextIsUnchanged() {
        val cache = ClusterLayoutSnapshots(directory)
        cache.layout(record, direction)
        val font = javax.swing.UIManager.getFont("Label.font")
        try {
            javax.swing.UIManager.put("Label.font", font.deriveFont(font.size2D + 3))
            var misses = 0
            val result = cache.layout(record, direction) {
                misses++
                record.initialLayout(direction)
            }
            assertEquals(1, misses)
            assertTrue(result.nodes.values.all { it.font?.size2D == font.size2D + 3 })
        } finally {
            javax.swing.UIManager.put("Label.font", font)
        }
    }

    @Test fun changedTopologyTitlesAndDirectionForceANewSolve() {
        val cache = ClusterLayoutSnapshots(directory)
        cache.layout(record, direction)
        val graph = record.graph
        fun miss(input: UnderstandingRecord, axis: LayoutDirection = direction) {
            assertFailsWith<IllegalStateException> {
                cache.layout(input, axis) { error("未命中") }
            }
        }
        miss(record, LayoutDirection.VERTICAL)
        miss(record.copy(graph = graph.copy(edges = graph.edges.reversed())))
        miss(record.copy(graph = graph.copy(nodes = graph.nodes.map { it.copy(label = it.label + "改变") })))
        miss(record.copy(graph = graph.copy(clusters = graph.clusters.dropLast(1))))
        miss(record.copy(graph = graph.copy(clusters = graph.clusters.map { it.copy(title = "另一组") })))
    }
}

internal fun snapshotFixture(): UnderstandingRecord {
    val (graph, groups) = groupedFlowFixture("paid-article-clusters")
    val grouped = graph.copy(clusters = groups.map { GraphCluster(it.id, it.title, it.nodeIds.toList()) })
    return UnderstandingRecord("paid", 1, null, null, "付费文章", "", null, grouped, 0)
}
