package com.lessplain.diagram.detail

import com.lessplain.diagram.geometry.DiagramTextMetrics
import com.lessplain.model.NodeDetail
import com.lessplain.ui.components.UnderstandingUiStyle as Style
import java.awt.*
import java.awt.geom.CubicCurve2D
import java.awt.geom.Path2D
import kotlin.math.roundToInt

/** 仅绘制当前窗口和两条渐隐的轮廓，避免展开时整张图重排。 */
internal fun paintFan(
    g: Graphics2D, frame: FanLayout, label: String, details: List<NodeDetail>,
    index: Int, hover: FanHit?, progress: Float, shift: Int,
) {
    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
    g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
    g.color = Style.canvas
    g.fillRect(0, 0, frame.width, frame.height)
    if (frame.width < 40 || frame.height < 40) return
    fun px(n: Int) = (n * frame.scale).roundToInt()
    val base = DiagramTextMetrics.font()
    val font = base.deriveFont(minOf(base.size2D, frame.pitch / 3.8f).coerceAtLeast(1f))
    val small = font.deriveFont(font.size2D * 0.86f)
    val root = frame.root
    val rows = frame.rows
    val accent = Style.graphSelection
    val arc = px(14)
    fun card(r: Rectangle, selected: Boolean, hot: Boolean) {
        g.color = if (selected) Style.graphSelectionSurface else Style.surface
        g.fillRoundRect(r.x, r.y, r.width, r.height, arc, arc)
        g.color = when {
            selected -> accent
            hot -> Style.nodeHoverBorder
            else -> Style.border
        }
        g.stroke = BasicStroke(if (selected) 1.65f * frame.scale else frame.scale)
        g.drawRoundRect(r.x, r.y, r.width, r.height, arc, arc)
    }
    fun line(text: String, x: Int, y: Int, width: Int, f: Font, color: Color) {
        if (width < 1) return
        g.font = f
        g.color = color
        val metrics = g.fontMetrics
        val value = javax.swing.plaf.basic.BasicGraphicsUtils.getClippedString(null, metrics, text, width)
        g.drawString(value, x, y + (metrics.ascent - metrics.descent) / 2)
    }
    val first = rows.keys.first()
    val last = rows.keys.last()
    for (i in listOf(first - 1, last + 1)) {
        if (i !in details.indices) continue
        val before = i < first
        val r = rows.getValue(if (before) first else last)
        val y = if (before) r.y - px(8) else r.y + r.height + px(8)
        val depth = if (before) -px(14) else px(14)
        g.paint = GradientPaint(0f, y.toFloat(), Style.alpha(Style.muted, 120), 0f, (y + depth).toFloat(), Style.alpha(Style.muted, 0))
        g.drawRoundRect(r.x + px(6), if (before) y - r.height else y, r.width - px(12), r.height, arc, arc)
    }
    val opacity = 0.35f + 0.65f * progress
    g.composite = AlphaComposite.SrcOver.derive(opacity)
    for ((i, bounds) in rows.entries.sortedBy { it.key == index }) {
        val r = Rectangle(bounds)
        r.translate(if (shift == 0) (px(18) * (1 - progress)).toInt() else 0, (shift * px(14) * (1 - progress)).toInt())
        val selected = i == index
        val x = r.maxX
        val y = r.centerY
        val end = root.x.toDouble()
        g.color = if (selected) accent else Style.edge
        g.stroke = BasicStroke((if (selected) 1.9f else 1f) * frame.scale)
        g.draw(CubicCurve2D.Double(x, y, x + (end - x) * .52, y,
            end - (end - x) * .48, root.centerY, end, root.centerY))
        card(r, selected, hover == FanHit.Row(i))
        val inset = px(10)
        val item = details[i]
        val center = y.toInt()
        line(item.title, r.x + inset, center - px(9), r.width - inset * 2,
            if (selected) font.deriveFont(Font.BOLD) else font, Style.foreground)
        line(item.location, r.x + inset, center + px(10), r.width - inset * 2, small, if (selected) accent else Style.muted)
    }
    g.composite = AlphaComposite.SrcOver
    card(root, true, hover == FanHit.Control("ESCAPE"))
    val inset = px(10)
    val w = (root.width - 2 * inset).coerceAtLeast(1)
    val bold = font.deriveFont(Font.BOLD)
    val lines = DiagramTextMetrics.lines(label, w, bold)
    val center = root.centerY.toInt()
    line(lines.firstOrNull().orEmpty(), root.x + inset, center - px(if (lines.size > 1) 18 else 10), w, bold, Style.foreground)
    if (lines.size > 1) line(lines[1] + if (lines.size > 2) "…" else "", root.x + inset, center, w, bold, Style.foreground)
    line("${index + 1} / ${details.size}   ·   收起", root.x + inset, center + px(19), w, small, accent)
    for ((key, r) in frame.controls) {
        if (key == "ESCAPE") continue
        val hot = hover == FanHit.Control(key)
        if (hot) {
            g.color = Style.controlHover
            g.fillOval(r.x, r.y, r.width, r.height)
        }
        val transform = g.transform
        g.translate(r.centerX, r.centerY)
        g.rotate(when (key) {
            "DOWN" -> Math.PI
            "RIGHT" -> Math.PI / 2
            "LEFT" -> -Math.PI / 2
            else -> 0.0
        })
        g.scale(frame.scale.toDouble(), frame.scale.toDouble())
        g.color = if (hot) accent else Style.muted
        g.stroke = BasicStroke(1.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        g.draw(Path2D.Double().apply { moveTo(-5.0, 2.5); lineTo(0.0, -2.5); lineTo(5.0, 2.5) })
        g.transform = transform
    }
}
