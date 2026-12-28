package com.lessplain.diagram.render

import com.lessplain.diagram.geometry.ChangeText
import com.lessplain.diagram.geometry.DiagramClusterText
import com.lessplain.diagram.geometry.LayoutDirection
import com.lessplain.diagram.layout.layoutUnderstandingClusters
import com.lessplain.diagram.layout.layoutUnderstandingGraph
import com.lessplain.model.*
import com.lessplain.model.graph.DiagramCluster
import java.awt.image.BufferedImage
import kotlin.test.*
import org.junit.jupiter.api.Test

class ChangeOverviewTest {
    private val graph = UnderstandingGraph(listOf(
        GraphNode("compare", "对照版本", "concept", change = NodeChange("打开当前工作区文件", "直接打开两次提交的 Diff")),
        GraphNode("toolbar", "切换视角", "concept", change = NodeChange("在底部面板切换", "从左上工具栏选择")),
        GraphNode("removed", "变更面板", "concept", change = NodeChange(before = "在底部选版本并记审查结果")),
        GraphNode("added", "版本校验", "concept", change = NodeChange(after = "保存前逐项核对源码所属版本".repeat(3))),
    ), emptyList())

    @Test fun independentChangesKeepOneColumnAndNoImpliedSteps() {
        graph.validate()
        for (direction in LayoutDirection.entries) {
            val layout = layoutUnderstandingGraph(graph, direction)
            val items = layout.nodes.values.toList()
            assertEquals(graph.nodes, items.map { it.node })
            assertTrue(layout.edges.isEmpty())
            assertTrue(items.map { it.bounds.centerX }.distinct().size == 1)
            assertTrue(items.zipWithNext().all { (a,b) -> b.bounds.minY - a.bounds.maxY in 36.0..44.0 })
            val image = BufferedImage(400, layout.bounds.height.toInt(), BufferedImage.TYPE_INT_ARGB)
            val g = image.createGraphics()
            try {
                DiagramNodePainter.paint(g, layout, null, null, emptyMap(), emptyMap(), emptySet(), emptySet())
            } finally { g.dispose() }
            for (item in items) {
                val change = assertNotNull(item.node.change)
                val text = ChangeText(item.node.label, change, assertNotNull(item.font), item.bounds.width.toInt(), false)
                assertEquals(text.height.toDouble(), item.bounds.height)
                assertEquals(change.before == null, text.before.isEmpty())
                assertEquals(change.after == null, text.after.isEmpty())
                val y = item.bounds.y.toInt() + text.bodyTop
                fun signColor(row: Int) = image.getRGB(15, y + text.rowHeight * row + 4)
                if (change.before != null && change.after != null) assertNotEquals(signColor(0), signColor(text.before.size))
            }
        }
    }

    @Test fun blankOrIdenticalSidesAreRejected() {
        for (invalid in listOf(NodeChange(), NodeChange("  "), NodeChange("同一行为", "同一行为"))) {
            assertFailsWith<UnderstandingInputException> {
                UnderstandingGraph(listOf(graph.nodes.first().copy(change = invalid)), emptyList()).validate()
            }
        }
    }

    @Test fun alignedPathGroupsUseFramePortsWithoutCrossingTitles() {
        val nodes = listOf(GraphNode("a", "旧版从底部选择版本并记录审查结果".repeat(3)),
            GraphNode("b", "核对版本"), GraphNode("c", "打开 IDEA 原生 Diff"))
        val flow = UnderstandingGraph(nodes, listOf(GraphEdge("ab", "a", "b", "call"), GraphEdge("bc", "b", "c", "call")))
        val groups = nodes.map { DiagramCluster(it.id, "src/main/kotlin/com/lessplain/explore/${it.id}", setOf(it.id), pathGroup = true) }
        val layout = layoutUnderstandingClusters(flow, groups)
        for ((index, edge) in layout.edges.withIndex()) {
            val source = layout.clusters[index]
            val target = layout.clusters[index + 1]
            assertEquals(source.bounds.maxY, edge.segments.first().y1, 0.01)
            assertEquals(target.bounds.minY, edge.arrowY, 0.01)
            assertEquals(target.bounds.centerX, edge.arrowX, 0.01)
            assertTrue(edge.segments.all { it.x1 == it.x2 && it.y2 >= it.y1 })
            assertTrue(edge.segments.none { it.crosses(DiagramClusterText.titleBounds(target)) })
            assertEquals(target.title, target.textLayout.titleLines.joinToString(""))
            assertTrue(target.textLayout.titleLines.drop(1).all { it.startsWith('/') })
        }
    }
}
