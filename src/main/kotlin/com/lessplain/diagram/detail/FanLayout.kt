package com.lessplain.diagram.detail

import java.awt.Point
import java.awt.Rectangle
import java.awt.geom.Rectangle2D
import kotlin.math.roundToInt

/** 排版只给分支留空。原节点仍使用展开前的尺寸，主图端口与按钮都跟随它。 */
internal data class DetailSize(
    val node: String,
    val rows: Int,
    val scale: Float,
    val rootWidth: Double,
    val rootHeight: Double,
    val hasHeading: Boolean,
) {
    fun px(value: Int) = (value * scale).roundToInt()
    val column = px(270)
    val extension = column + px(62)
    val header = if (hasHeading) px(36) else 0
    val pitch = px(64)
    val padding = if (rows > 1) px(42) else 0
    private val height = maxOf(rootHeight, (header + 2 * padding + rows * pitch).toDouble())

    fun reserve(normal: Pair<Double, Double>) =
        maxOf(normal.first, rootWidth) + extension to maxOf(normal.second, height)

    fun area(root: Rectangle2D) = Rectangle2D.Double(
        root.x - extension, root.centerY - height / 2, extension + root.width, height,
    )
}

internal sealed interface FanHit {
    data class Row(val index: Int) : FanHit
    data class Control(val name: String) : FanHit
}

/** 命中和绘制相对同一个分支起点。原节点由画布正常绘制，只有左侧内容由细讲绘制。 */
internal data class FanLayout(
    val area: Rectangle2D.Double,
    val scale: Float,
    val root: Rectangle,
    val heading: Rectangle?,
    val rows: Map<Int, Rectangle>,
    val controls: Map<String, Rectangle>,
    val pitch: Int,
) {
    fun hit(point: Point): FanHit? {
        controls.entries.firstOrNull { it.value.contains(point) }?.let { return FanHit.Control(it.key) }
        rows.entries.firstOrNull { it.value.contains(point) }?.let { return FanHit.Row(it.key) }
        return null
    }
}

/** 翻篇或滚动时复用同一列空间，短篇居中。单条无需给上下箭头留空。 */
internal fun DetailSize.layout(
    bounds: Rectangle2D, count: Int, index: Int, previous: Boolean, next: Boolean,
): FanLayout {
    val area = area(bounds)
    val button = px(28)
    val visible = minOf(count, rows)
    val first = (index - (visible - 1) / 2).coerceIn(0, count - visible)
    val top = (area.height.toInt() + header - visible * pitch) / 2
    val root = Rectangle(extension, ((area.height - bounds.height) / 2).roundToInt(),
        bounds.width.roundToInt(), bounds.height.roundToInt())
    val items = (first until first + visible).associateWith { i ->
        Rectangle(0, top + (i - first) * pitch + px(4), column, pitch - px(8))
    }
    val inset = if (previous || next) button else 0
    val heading = if (hasHeading) Rectangle(inset, 0, column - 2 * inset, button) else null
    val x = (column - button) / 2
    val controls = buildMap {
        put("ESCAPE", root)
        if (index > 0) put("UP", Rectangle(x, top - button - px(10), button, button))
        if (index + 1 < count) put("DOWN", Rectangle(x, top + visible * pitch + px(10), button, button))
        if (previous) put("LEFT", Rectangle(0, 0, button, button))
        if (next) put("RIGHT", Rectangle(column - button, 0, button, button))
    }
    return FanLayout(area, scale, root, heading, items, controls, pitch)
}
