package com.lessplain.diagram.geometry

import java.awt.Font
import java.awt.geom.Rectangle2D
import javax.swing.UIManager
import kotlin.math.min

/** 放置图形前先测量标题，避免长问题与节点重叠。 */
internal data class ClusterTextLayout(
    val titleLines: List<String>,
    val titleLineHeight: Int,
    val height: Double,
)

internal object DiagramClusterText {
    private const val HORIZONTAL_PADDING = 18.0
    private const val TOP_PADDING = 16.0
    private const val BOTTOM_PADDING = 16.0
    private const val MAX_TEXT_WIDTH = 640

    private val baseFont: Font get() = UIManager.getFont("Label.font") ?: Font("Dialog", Font.PLAIN, 12)
    val titleFont: Font get() = baseFont.deriveFont(Font.BOLD)

    fun measure(title: String, width: Double): ClusterTextLayout {
        val availableWidth = min((width - HORIZONTAL_PADDING * 2 - 84).toInt(), MAX_TEXT_WIDTH).coerceAtLeast(1)
        val metrics = DiagramTextMetrics.metrics(titleFont)
        val titleLines = wrap(title, availableWidth, metrics::stringWidth)
        val height = TOP_PADDING + titleLines.size * metrics.height + BOTTOM_PADDING
        return ClusterTextLayout(titleLines, metrics.height, height)
    }

    fun titleBounds(cluster: PlacedCluster): Rectangle2D.Double = Rectangle2D.Double(
        cluster.bounds.x + HORIZONTAL_PADDING,
        cluster.bounds.y + TOP_PADDING,
        cluster.bounds.width - HORIZONTAL_PADDING * 2,
        cluster.textLayout.titleLines.size * cluster.textLayout.titleLineHeight.toDouble(),
    )

    fun foldBounds(cluster: PlacedCluster): Rectangle2D.Double {
        if (cluster.compact) return Rectangle2D.Double(cluster.bounds.x + 8, cluster.bounds.centerY - 14, 28.0, 28.0)
        val title = titleBounds(cluster)
        return Rectangle2D.Double(title.x, title.y - 3, 24.0, 24.0)
    }

    fun summaryTitle(title: String) = title.substringAfterLast("  ›  ").replace('\n', ' ')

    /** 按半倍缩放后实际绘制的字号预留标题、箭头、计数和间距。 */
    fun summaryWidth(title: String, count: Int): Double {
        val font = titleFont
        val metrics = DiagramTextMetrics.metrics(font.deriveFont(font.size2D * 0.84f))
        val badge = maxOf(22, metrics.stringWidth(count.toString()) + 12)
        return (2.0 * (metrics.stringWidth(summaryTitle(title)) + badge + 44)).coerceIn(208.0, 480.0)
    }

    fun editBounds(cluster: PlacedCluster): Rectangle2D.Double {
        val title = titleBounds(cluster)
        return Rectangle2D.Double(title.maxX - 24, title.y - 3, 24.0, 24.0)
    }

    fun questionBounds(cluster: PlacedCluster): Rectangle2D.Double = editBounds(cluster).let { Rectangle2D.Double(it.x - 28, it.y, 24.0, 24.0) }

    private fun wrap(value: String, width: Int, measure: (String) -> Int): List<String> {
        val lines = mutableListOf<String>()
        value.split('\n').forEach { paragraph ->
            if (measure(paragraph) <= width) {
                lines += paragraph
                return@forEach
            }
            val current = StringBuilder()
            fun append(token: String) {
                if (current.isNotEmpty() && measure(current.toString() + token) > width) {
                    lines += current.toString()
                    current.clear()
                }
                current.append(token)
            }
            // 长路径优先在目录边界换行，只有过长的单段才拆开。
            val path = '/' in paragraph
            paragraph.split('/').forEachIndexed { index, part ->
                val token = if (index == 0) part else "/$part"
                if (path && measure(token) <= width) append(token)
                else token.codePoints().forEach { append(String(Character.toChars(it))) }
            }
            lines += current.toString()
        }
        return lines.ifEmpty { listOf("") }
    }
}
