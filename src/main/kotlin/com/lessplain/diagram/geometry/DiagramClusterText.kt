package com.lessplain.diagram.geometry

import java.awt.Font
import java.awt.geom.Rectangle2D
import java.awt.image.BufferedImage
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
        val graphics = BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB).createGraphics()
        try {
            val availableWidth = min((width - HORIZONTAL_PADDING * 2 - 56).toInt(), MAX_TEXT_WIDTH)
                .coerceAtLeast(1)
            val titleMetrics = graphics.getFontMetrics(titleFont)
            val titleLines = wrap(title, availableWidth, titleMetrics::stringWidth)
            val height = TOP_PADDING + titleLines.size * titleMetrics.height + BOTTOM_PADDING
            return ClusterTextLayout(titleLines, titleMetrics.height, height)
        } finally {
            graphics.dispose()
        }
    }

    fun titleBounds(cluster: PlacedCluster): Rectangle2D.Double = Rectangle2D.Double(
        cluster.bounds.x + HORIZONTAL_PADDING,
        cluster.bounds.y + TOP_PADDING,
        cluster.bounds.width - HORIZONTAL_PADDING * 2,
        cluster.textLayout.titleLines.size * cluster.textLayout.titleLineHeight.toDouble(),
    )

    fun editBounds(cluster: PlacedCluster): Rectangle2D.Double {
        val title = titleBounds(cluster)
        return Rectangle2D.Double(title.maxX - 24, title.y - 3, 24.0, 24.0)
    }

    fun questionBounds(cluster: PlacedCluster): Rectangle2D.Double = editBounds(cluster).let { Rectangle2D.Double(it.x - 28, it.y, 24.0, 24.0) }

    private fun wrap(value: String, width: Int, measure: (String) -> Int): List<String> {
        val lines = mutableListOf<String>()
        value.split('\n').forEach { paragraph ->
            val current = StringBuilder()
            paragraph.codePoints().forEach { point ->
                val char = String(Character.toChars(point))
                if (current.isNotEmpty() && measure(current.toString() + char) > width) {
                    lines += current.toString()
                    current.clear()
                }
                current.append(char)
            }
            lines += current.toString()
        }
        return lines.ifEmpty { listOf("") }
    }
}
