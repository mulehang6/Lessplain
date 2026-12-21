package com.lessplain.diagram.detail

import com.lessplain.diagram.geometry.DiagramTextMetrics
import com.lessplain.model.NodeDetail
import com.lessplain.ui.components.UnderstandingUiStyle as Style
import java.awt.*
import java.awt.geom.CubicCurve2D
import java.awt.geom.Path2D
import kotlin.math.roundToInt

/** 展开区域使用原节点的世界坐标和画布变换，鼠标与绘制共享同一帧几何。 */
internal data class FanContent(
    val node: String, val layout: FanLayout, val heading: String, val steps: List<NodeDetail>,
    val index: Int, val hover: FanHit?, val progress: Float, val shift: Int, val reveal: Double = 1.0,
) {
    fun paint(g: Graphics2D) {
        if (reveal <= 0.0) return
        val copy = g.create() as Graphics2D
        try {
            // 从原节点左侧端口展开，跟随分组让出空间的进度。
            copy.translate(layout.area.x + layout.root.x * (1 - reveal),
                layout.area.y + layout.root.centerY * (1 - reveal))
            copy.scale(reveal, reveal)
            paintFan(copy, layout, heading, steps, index, hover, progress, shift)
        } finally { copy.dispose() }
    }
}

/** 仅绘制当前窗口和两条渐隐的轮廓。 */
internal fun paintFan(
    g: Graphics2D, frame: FanLayout, heading: String, details: List<NodeDetail>,
    index: Int, hover: FanHit?, progress: Float, shift: Int,
) {
    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
    g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
    fun px(n: Int) = (n * frame.scale).roundToInt()
    val base = DiagramTextMetrics.font()
    val font = base.deriveFont(minOf(base.size2D, frame.pitch / 3.8f).coerceAtLeast(1f))
    val small = font.deriveFont(font.size2D * 0.86f)
    val root = frame.root
    val rows = frame.rows
    val accent = Style.graphSelection
    val arc = px(14)
    fun card(r: Rectangle, selected: Boolean, hot: Boolean) {
        g.color = Style.nodeShadow
        g.fillRoundRect(r.x, r.y + px(2), r.width, r.height, arc, arc)
        g.color = if (selected) Style.graphSelectionSurface else Style.node
        g.fillRoundRect(r.x, r.y, r.width, r.height, arc, arc)
        g.color = when {
            selected -> accent
            hot -> Style.nodeHoverBorder
            else -> Style.nodeBorder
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
    frame.heading?.let { header ->
        val headerFont = font.deriveFont(Font.BOLD)
        val titleWidth = minOf(header.width, g.getFontMetrics(headerFont).stringWidth(heading))
        line(heading, header.x + (header.width - titleWidth) / 2, header.centerY.toInt(), titleWidth, headerFont, Style.foreground)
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
        g.stroke = BasicStroke((if (selected) 1.9f else 1.5f) * frame.scale, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        g.draw(CubicCurve2D.Double(x, y, x + (end - x) * .52, y,
            end - (end - x) * .48, root.centerY, end, root.centerY))
        card(r, selected, hover == FanHit.Row(i))
        val inset = px(10)
        val item = details[i]
        val center = y.toInt()
        line(item.title, r.x + inset, center - px(9), r.width - inset * 2,
            if (selected) font.deriveFont(Font.BOLD) else font, Style.foreground)
        val source = if (details.size == 1) item.location else "${i + 1}   ·   ${item.location}"
        line(source, r.x + inset, center + px(10), r.width - inset * 2, small, if (selected) accent else Style.edge)
    }
    g.composite = AlphaComposite.SrcOver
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
