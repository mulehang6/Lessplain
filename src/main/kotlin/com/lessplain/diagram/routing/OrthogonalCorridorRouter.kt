package com.lessplain.diagram.routing

import com.lessplain.diagram.geometry.RoutingSegment
import java.awt.geom.Point2D
import java.awt.geom.Rectangle2D
import java.util.PriorityQueue
import kotlin.math.abs

/** 方向是状态的一部分。曼哈顿距离是可达代价的下界，保证 A* 不会跳过更短的合法通道。 */
internal fun routeOrthogonalCorridor(
    start: Point2D.Double,
    end: Point2D.Double,
    edgeId: String,
    boxes: List<Rectangle2D>,
    obstacles: EdgeRoutingObstacles,
    occupiedChannels: (Boolean) -> DoubleArray,
): List<Point2D.Double>? {
    fun channels(horizontal: Boolean): DoubleArray {
        val first = if (horizontal) start.y else start.x
        val last = if (horizontal) end.y else end.x
        val middle = (first + last) / 2
        val lanes = RoutingChannels(34 + 2 * boxes.size)
        lanes.add(first)
        lanes.add(last)
        for (box in boxes) {
            lanes.add((if (horizontal) box.minY else box.minX) - 12)
            lanes.add((if (horizontal) box.maxY else box.maxX) + 12)
        }
        lanes.addClosest(occupiedChannels(horizontal), middle, 32)
        return lanes.sorted()
    }
    val xs = channels(false)
    val ys = channels(true)
    val columns = xs.size
    val size = columns * ys.size
    val startIndex = ys.binarySearch(start.y) * columns + xs.binarySearch(start.x)
    val endIndex = ys.binarySearch(end.y) * columns + xs.binarySearch(end.x)
    val distances = DoubleArray(size * 2) { Double.POSITIVE_INFINITY }
    val previous = IntArray(size * 2) { -1 }
    // 同一个网格边的碰撞代价与进入方向无关。缓存只在本次请求、当前障碍集合内有效。
    val weights = DoubleArray(size * 2) { -1.0 }
    data class Step(val state: Int, val distance: Double, val estimate: Double)
    val pending = PriorityQueue<Step> { a, b ->
        val byBound = a.estimate.compareTo(b.estimate)
        if (byBound != 0) byBound else {
            val byDistance = b.distance.compareTo(a.distance)
            if (byDistance != 0) byDistance else a.state.compareTo(b.state)
        }
    }
    for (axis in 0..1) {
        distances[startIndex * 2 + axis] = 0.0
        pending.add(Step(startIndex * 2 + axis, 0.0, 0.0))
    }
    fun point(index: Int) = Point2D.Double(xs[index % columns], ys[index / columns])
    while (pending.isNotEmpty()) {
        val step = pending.remove()
        if (step.distance > distances[step.state]) continue
        val index = step.state / 2
        if (index == endIndex) return buildList {
            var state = step.state
            while (state >= 0) {
                add(point(state / 2))
                state = previous[state]
            }
        }.asReversed()
        val x = index % columns
        val y = index / columns
        fun relax(next: Int, axis: Int) {
            val state = next * 2 + axis
            val tx = xs[next % columns]
            val ty = ys[next / columns]
            val candidate = step.distance + abs(tx - xs[x]) + abs(ty - ys[y]) +
                if (axis != step.state % 2) 8.0 else 0.0
            if (candidate >= distances[state]) return
            val key = minOf(index, next) * 2 + axis
            if (weights[key] < 0.0) {
                weights[key] = obstacles.corridorCost(RoutingSegment(xs[x], ys[y], tx, ty), edgeId)
            }
            val cost = candidate + weights[key]
            if (cost >= distances[state]) return
            distances[state] = cost
            previous[state] = step.state
            // 若当前轴无法直达终点，剩余路径至少还要转一次弯。
            val turn = if (if (axis == 0) ty != end.y else tx != end.x) 8.0 else 0.0
            pending.add(Step(state, cost, cost + abs(end.x - tx) + abs(end.y - ty) + turn))
        }
        if (x > 0) relax(index - 1, 0)
        if (x + 1 < columns) relax(index + 1, 0)
        if (y > 0) relax(index - columns, 1)
        if (y + 1 < ys.size) relax(index + columns, 1)
    }
    return null
}
