package com.lessplain.diagram.routing

import java.awt.geom.Rectangle2D
import kotlin.math.floor

/**
 * 每个布线场景独占一个索引。用访问序号去重跨格的同一条预留，查询不再创建临时集合。
 * 回调只做几何计算，不能在同一索引上嵌套查询或修改预留。
 */
internal class RoutingSpatialIndex<T> {
    internal class Entry<T>(val value: T, var seen: Long = 0)
    internal val cells = hashMapOf<Long, MutableList<Entry<T>>>()
    internal var serial = 0L

    fun add(bounds: Rectangle2D, value: T) {
        val entry = Entry(value)
        eachCell(bounds, 0.0) { cells.getOrPut(it) { arrayListOf() }.add(entry) }
    }

    fun remove(bounds: Rectangle2D, value: T) {
        eachCell(bounds, 0.0) { key ->
            val entries = cells[key] ?: return@eachCell
            val i = entries.indexOfFirst { it.value === value }
            if (i >= 0) entries.removeAt(i)
            if (entries.isEmpty()) cells.remove(key)
        }
    }

    inline fun visit(bounds: Rectangle2D, margin: Double = 0.0, visit: (T) -> Unit) {
        val stamp = ++serial
        eachCell(bounds, margin) { key ->
            val entries = cells[key] ?: return@eachCell
            for (i in entries.indices) {
                val entry = entries[i]
                if (entry.seen == stamp) continue
                entry.seen = stamp
                visit(entry.value)
            }
        }
    }

    internal inline fun eachCell(bounds: Rectangle2D, margin: Double, visit: (Long) -> Unit) {
        val left = floor((bounds.minX - margin) / 160).toInt()
        val right = floor((bounds.maxX + margin) / 160).toInt()
        val top = floor((bounds.minY - margin) / 160).toInt()
        val bottom = floor((bounds.maxY + margin) / 160).toInt()
        for (x in left..right) for (y in top..bottom) {
            // 低位混入列号，避免 JVM 的 Long.hashCode 将对角格集中进同一桶。
            visit((x.toLong() shl 32) or ((y xor (x * 31)).toLong() and 0xffffffffL))
        }
    }
}
