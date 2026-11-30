package com.lessplain.diagram.geometry

import java.awt.Font
import java.awt.geom.Rectangle2D
import kotlin.math.ceil

/** 分叉标记的空间在测量和绘制时使用同一组尺寸。 */
internal object DiagramNodeGeometry {
    fun iconSize(font: Font): Double = font.size2D.toDouble()
    fun textInset(font: Font, branch: Boolean): Int = if (branch) ceil(iconSize(font) * 1.5).toInt() else 0

    fun iconBounds(bounds: Rectangle2D, font: Font, ascent: Int, descent: Int): Rectangle2D.Double {
        val size = iconSize(font)
        return Rectangle2D.Double(bounds.x + 12, bounds.y + 14 + (ascent + descent - size) / 2, size, size)
    }
}
