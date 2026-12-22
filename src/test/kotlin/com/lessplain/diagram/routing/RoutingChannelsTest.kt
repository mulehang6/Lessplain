package com.lessplain.diagram.routing

import org.junit.jupiter.api.Test
import kotlin.test.assertContentEquals

class RoutingChannelsTest {
    @Test fun closestCoordinatesMatchExhaustiveRankingIncludingTiesAndEmptyInput() {
        val random = kotlin.random.Random(7)
        for (count in 0..120) {
            val input = List(count) { random.nextInt(-50, 50).toDouble() }
            val base = RoutingChannels(0).apply { input.forEach(::add) }.sorted()
            assertContentEquals(input.distinct().sorted().toDoubleArray(), base)
            for (mid in listOf(-100.0, 2.5, 5.0, 120.0)) {
                val expected = input.distinct().sortedWith(compareBy<Double> { kotlin.math.abs(it - mid) }
                    .thenBy { it }).take(32).sorted()
                val nearest = RoutingChannels(0).apply { addClosest(base, mid, 32) }
                assertContentEquals(expected.toDoubleArray(), nearest.sorted())
            }
        }
    }
}
