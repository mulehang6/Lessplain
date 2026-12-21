package com.lessplain.diagram.render

import com.lessplain.diagram.geometry.DiagramClusterText
import com.lessplain.diagram.geometry.PlacedCluster
import com.lessplain.diagram.geometry.DiagramTextMetrics
import com.lessplain.ui.components.UnderstandingUiStyle as Theme
import java.awt.BasicStroke
import java.awt.Font
import java.awt.Graphics2D
import java.awt.Rectangle
import java.awt.geom.RoundRectangle2D
import kotlin.math.roundToInt

/** 收起分组的文字以屏幕像素测量，计数与标题独立。极小总览优先保留轮廓和计数。 */
internal fun paintFoldedCluster(
    graphics: Graphics2D, cluster: PlacedCluster, rect: Rectangle, zoom: Double,
    selected: Boolean, linked: Boolean, edits: Int,
) {
    if (rect.isEmpty || !graphics.hitClip(rect.x, rect.y, rect.width, rect.height)) return
    val g = graphics.create(rect.x, rect.y, rect.width, rect.height) as Graphics2D
    try {
        val w = rect.width
        val h = rect.height
        val arc = minOf(Theme.GROUP_ARC, h / 2).toDouble()
        val shape = RoundRectangle2D.Double(1.0, 1.0, w - 2.0, h - 2.0, arc, arc)
        val accent = if (linked) Theme.accent else Theme.graphSelection
        g.color = when {
            linked -> Theme.focusSurface
            selected -> Theme.graphSelectionSurface
            else -> Theme.groupHeader
        }
        g.fill(shape)
        g.stroke = BasicStroke(if (selected || linked) 1.6f else 1f)
        g.color = if (selected || linked) accent else Theme.nodeBorder
        g.draw(shape)
        if (h < 14 || w < 36) return

        val font = DiagramClusterText.titleFont
        val size = minOf(font.size2D * zoom.toFloat().coerceIn(0.84f, 1.16f), h * 0.48f)
        val badge = cluster.nodeIds.size.toString() + if (edits > 0) "  Δ$edits" else ""
        g.font = font.deriveFont(Font.PLAIN, size * 0.92f)
        val metrics = g.fontMetrics
        val textWidth = metrics.stringWidth(badge)
        val badgeHeight = minOf(h - 4, metrics.height + 4)
        val badgeWidth = maxOf(badgeHeight, textWidth + 12)
        val pad = (12 * zoom).roundToInt().coerceIn(6, 16)
        val badgeX = w - pad - badgeWidth
        if (badgeX < 2) return
        g.color = if (selected || linked) Theme.alpha(accent, 38) else Theme.nodeBorder
        g.fillRoundRect(badgeX, (h - badgeHeight) / 2, badgeWidth, badgeHeight, badgeHeight, badgeHeight)
        g.color = if (edits > 0) Theme.warning else Theme.foreground
        g.drawString(badge, badgeX + (badgeWidth - textWidth) / 2, (h + metrics.ascent - metrics.descent) / 2)

        val left = (38 * zoom).roundToInt().coerceAtLeast(21)
        if (badgeX <= left) return
        val arrow = g.create() as Graphics2D
        try {
            arrow.translate((22 * zoom).coerceAtLeast(10.0), h / 2.0)
            val scale = zoom.coerceIn(0.8, 1.3)
            arrow.scale(scale, scale)
            arrow.color = Theme.foreground
            arrow.stroke = BasicStroke(1.7f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
            arrow.drawPolyline(intArrayOf(-2, 3, -2), intArrayOf(-5, 0, 5), 3)
        } finally { arrow.dispose() }
        g.font = font.deriveFont(size)
        g.color = Theme.foreground
        val label = DiagramTextMetrics.elide(DiagramClusterText.summaryTitle(cluster.title), badgeX - pad - left, g.fontMetrics)
        g.drawString(label, left, (h + g.fontMetrics.ascent - g.fontMetrics.descent) / 2)
    } finally { g.dispose() }
}
