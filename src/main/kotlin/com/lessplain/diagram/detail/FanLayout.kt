package com.lessplain.diagram.detail

import java.awt.Point
import java.awt.Rectangle
import kotlin.math.roundToInt

internal sealed interface FanHit {
    data class Row(val index: Int) : FanHit
    data class Control(val name: String) : FanHit
}

/** 命中和绘制共用最终矩形。渐隐的前后预览没有命中区域。 */
internal data class FanLayout(
    val width: Int,
    val height: Int,
    val scale: Float,
    val root: Rectangle,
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

/** 依据画布高度保留一到四条。首尾不循环，左右箭头只出现在有相邻节点的一侧。 */
internal fun fanLayout(
    width: Int, height: Int, count: Int, index: Int, uiScale: Float, previous: Boolean, next: Boolean,
): FanLayout {
    val scale = minOf(uiScale, width / 290f, height / 154f).coerceAtLeast(0.01f)
    fun px(value: Int) = (value * scale).roundToInt()
    val span = minOf(width, px(730))
    val left = (width - span) / 2
    val button = px(28)
    val gap = minOf(px(92), span / 8)
    val rowX = left + button + px(5)
    val usable = span - 2 * (button + px(5)) - gap
    val rowWidth = (usable * 0.57).roundToInt()
    val mid = height / 2
    val root = Rectangle(rowX + rowWidth + gap, mid - px(38), usable - rowWidth, px(76))
    val available = (height - 2 * (button + px(16))).coerceAtLeast(1)
    val visible = minOf(count, (available / px(54).coerceAtLeast(1)).coerceIn(1, 4))
    val first = (index - (visible - 1) / 2).coerceIn(0, count - visible)
    val pitch = minOf(px(68), available / visible)
    val top = mid - visible * pitch / 2
    val rows = (first until first + visible).associateWith { i ->
        Rectangle(rowX, top + (i - first) * pitch + px(4), rowWidth, pitch - px(8))
    }
    val x = rowX + (rowWidth - button) / 2
    val controls = buildMap {
        put("ESCAPE", root)
        if (index > 0) put("UP", Rectangle(x, top - button - px(12), button, button))
        if (index + 1 < count) put("DOWN", Rectangle(x, top + visible * pitch + px(12), button, button))
        if (previous) put("LEFT", Rectangle(left + px(2), mid - button / 2, button, button))
        if (next) put("RIGHT", Rectangle(left + span - button - px(2), mid - button / 2, button, button))
    }
    return FanLayout(width, height, scale, root, rows, controls, pitch)
}
