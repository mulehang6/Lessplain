package com.lessplain.diagram.routing

/** 通道坐标在收集完后一次排序去重，避免每条边重复创建装箱集合。 */
internal class RoutingChannels(capacity: Int) {
    private var values = DoubleArray(capacity.coerceAtLeast(8))
    private var size = 0

    fun add(value: Double) {
        if (size == values.size) values = values.copyOf(size * 2)
        values[size++] = value
    }

    fun sorted(): DoubleArray {
        values.sort(0, size)
        var unique = 0
        for (i in 0 until size) {
            val v = values[i]
            if (unique == 0 || v != values[unique - 1]) values[unique++] = v
        }
        return values.copyOf(unique)
    }

    /** 二分找到中点，再按距离向两侧取值。等距时优先较小的坐标。 */
    fun addClosest(base: DoubleArray, mid: Double, count: Int) {
        var right = base.binarySearch(mid).let { if (it < 0) -it - 1 else it }
        var left = right - 1
        repeat(minOf(count, base.size)) {
            if (right == base.size || left >= 0 && mid - base[left] <= base[right] - mid) add(base[left--])
            else add(base[right++])
        }
    }
}
