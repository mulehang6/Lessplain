package com.lessplain.diagram.routing

import java.awt.geom.Rectangle2D
import kotlin.test.*
import org.junit.jupiter.api.Test

class RoutingSpatialIndexTest {
    private data class Reservation(val owner: String)

    @Test fun everyReservationIsVisitedOnceAndRemovedByIdentity() {
        val spansCells = Rectangle2D.Double(-324.0, -81.0, 940.0, 441.0)
        val index = RoutingSpatialIndex<Reservation>()
        val first = Reservation("same")
        val second = first.copy()
        index.add(spansCells, first)
        index.add(spansCells, second)
        val hits = mutableListOf<Reservation>()
        index.visit(spansCells) { hits.add(it) }
        assertEquals(2, hits.size)
        index.remove(spansCells, second)
        hits.clear()
        index.visit(spansCells) { hits.add(it) }
        assertSame(first, hits.single())
        index.remove(spansCells, first)
        index.visit(spansCells) { fail("removed reservation") }
    }

    @Test fun marginReachesAcrossZeroAndEarlyReturnDoesNotPoisonTheNextQuery() {
        val index = RoutingSpatialIndex<String>()
        index.add(Rectangle2D.Double(-2.0, 3.0, 1.0, 1.0), "left")
        val box = Rectangle2D.Double(1.0, 3.0, 1.0, 1.0)
        fun nearby(margin: Double): Boolean {
            index.visit(box, margin) { return true }
            return false
        }
        assertFalse(nearby(0.0))
        assertTrue(nearby(4.0))
        assertTrue(nearby(4.0))
    }
}
