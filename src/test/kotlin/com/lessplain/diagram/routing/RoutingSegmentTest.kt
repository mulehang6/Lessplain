package com.lessplain.diagram.routing

import com.lessplain.diagram.geometry.*
import com.lessplain.model.GraphEdge
import java.awt.geom.Path2D
import java.awt.geom.Point2D
import java.awt.geom.Rectangle2D
import kotlin.random.Random
import kotlin.test.assertEquals
import org.junit.jupiter.api.Test

class RoutingSegmentTest {
    @Test fun axisAndCornerChecksMatchJava2DIncludingBoundaryTouches() {
        val rng = Random(8241)
        fun point() = rng.nextInt(-10, 11).toDouble()
        repeat(4000) {
            val x = point()
            val y = point()
            val segment = RoutingSegment(x, y, if (it % 3 == 0) x else point(), if (it % 3 == 1) y else point())
            val box = Rectangle2D.Double(point(), point(), 7.0, 4.0)
            assertEquals(box.intersectsLine(x, y, segment.x2, segment.y2), segment.crosses(box), "$segment $box")
        }
    }

    @Test fun sweepPreservesBridgeOrderAndRepeatedIntersections() {
        val random = Random(20261)
        for (vertical in listOf(true, false)) {
            val edges = List(100) { i ->
                val x = random.nextInt(if (vertical) 100 else 700).toDouble()
                val y = random.nextInt(if (vertical) 700 else 100).toDouble()
                val path = Path2D.Double().apply {
                    moveTo(x, y)
                    lineTo(x + 80, y)
                    lineTo(x + 80, y + 60)
                    lineTo(x, y + 60)
                    lineTo(x, y)
                    lineTo(x + 80, y)
                }
                PlacedEdge(GraphEdge("e$i", "a", "b", "call"), path, x + 80, y, 1.0, 0.0, x, y)
            }
            val expected = buildList {
                for (i in edges.indices) for (j in i + 1 until edges.size) {
                    val points = linkedSetOf<Pair<Double, Double>>()
                    for (a in edges[i].segments) for (b in edges[j].segments) crossingPoint(a, b)?.let(points::add)
                    for ((x, y) in points) add(DiagramCrossing("e$i", "e$j", Point2D.Double(x, y)))
                }
            }
            assertEquals(expected, diagramCrossings(edges))
        }
    }
}
