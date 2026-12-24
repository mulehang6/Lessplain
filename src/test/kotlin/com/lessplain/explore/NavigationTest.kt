package com.lessplain.explore

import com.lessplain.diagram.*
import com.lessplain.diagram.interaction.selectUnderstandingNode
import com.lessplain.diagram.layout.layoutUnderstandingClusters
import com.lessplain.diagram.viewport.fitContent
import com.lessplain.model.*
import com.lessplain.model.graph.DiagramCluster
import com.lessplain.model.graph.GraphCluster
import java.awt.event.MouseEvent
import java.awt.geom.Point2D
import java.awt.geom.Rectangle2D
import javax.swing.SwingUtilities
import kotlin.test.*
import org.junit.jupiter.api.Test

class NavigationTest {
    @Test fun transformRoundTripWithLetterbox() {
        val box = Rectangle2D.Double(-310.0, 610.0, 4300.0, 380.0)
        val projection = MapProjection(box, 150, 90)
        val map = projection.project(box)
        val point = projection.inverse(Point2D.Double(map.centerX, map.centerY))
        assertEquals(box.centerX, point.x, 1e-5)
        assertEquals(box.centerY, point.y, 1e-5)
    }

    @Test fun minimapAndFoldsPreserveAllNodeAndGroupCoordinates() {
        val graph = UnderstandingGraph((0..23).map { GraphNode("n$it", "流程 $it") },
            (0..22).map { GraphEdge("e$it", "n$it", "n${it + 1}", "call") },
            clusters = (0..5).map { i -> GraphCluster("g$i", "组 $i", (0..3).map { "n${i * 4 + it}" }) })
        val record = UnderstandingRecord("r", 1, null, null, "测试", "", null, graph, 1L)
        val base = layoutUnderstandingClusters(graph, graph.clusters.map { DiagramCluster(it.id, it.title, it.nodeIds.toSet()) })
        SwingUtilities.invokeAndWait {
            val d = createUnderstandingDiagram(record)
            try {
                d.layout = base
                d.setSize(720, 480)
                d.doLayout()
                d.fitContent()
                d.zoom = 1.0
                val map = d.minimap
                val target = base.nodes.getValue("n23").bounds
                val point = MapProjection(base.bounds, map.width, map.height).project(target)
                val before = d.center
                val start = System.nanoTime()
                map.dispatchEvent(MouseEvent(map, MouseEvent.MOUSE_PRESSED, 0, 0, point.centerX.toInt(),
                    point.centerY.toInt(), 1, false, MouseEvent.BUTTON1))
                assertNotEquals(before, d.center)
                assertTrue(d.center.distance(target.centerX, target.centerY) < 180)
                d.selectUnderstandingNode("n23", notify = true)
                val jump = System.nanoTime() - start
                assertEquals("n23", d.currentNodeId)
                d.selectUnderstandingNode("n0", notify = true)
                val startFit = System.nanoTime()
                d.fitContent()
                d.selectUnderstandingNode("n23", notify = true)
                d.zoom = 1.0
                val fit = System.nanoTime() - startFit
                println("定位并恢复 1:1，缩略图 2 步（处理 ${jump}ns），全图 3 步（处理 ${fit}ns），不含绘制和人工时间")
                assertEquals("n23", d.currentNodeId)
                d.layers.fold("g5")
                d.layers.reveal("n23")
                assertTrue(d.layers.folded.isEmpty())
                assertSame(base, d.layout)
                assertEquals(1.0, d.zoom)
            } finally {
                d.dispose()
            }
        }
    }
}
