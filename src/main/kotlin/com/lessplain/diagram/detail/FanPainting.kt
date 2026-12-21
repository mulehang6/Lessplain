package com.lessplain.diagram.detail

import com.lessplain.diagram.geometry.DiagramTextMetrics
import com.lessplain.diagram.render.GraphControlIcon
import com.lessplain.diagram.render.GraphControlIconKind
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
    val pageNumber: String = "",
) {
    fun paint(g: Graphics2D) {
        if (reveal <= 0.0) return
        val copy = g.create() as Graphics2D
        try {
            // 从原节点左侧端口展开，跟随分组让出空间的进度。
            copy.translate(layout.area.x + layout.root.x * (1 - reveal),
                layout.area.y + layout.root.centerY * (1 - reveal))
            copy.scale(reveal, reveal)
            paintFan(copy, layout, heading, steps, index, hover, progress, shift, pageNumber)
        } finally { copy.dispose() }
    }
}

private val detailIcon = GraphControlIcon(GraphControlIconKind.DETAILS)

/** 篇名与条目共用左边界及分支图标。页码和翻篇按钮独立于标题裁切区域。 */
private fun paintFan(
    g: Graphics2D, frame: FanLayout, heading: String, details: List<NodeDetail>,
    index: Int, hover: FanHit?, progress: Float, shift: Int, pageNumber: String,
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
    val header = frame.heading
    val icon = g.create() as Graphics2D
    try {
        icon.translate(header.x + px(2), header.centerY.toInt() - px(8))
        icon.scale(frame.scale.toDouble(), frame.scale.toDouble())
        detailIcon.paintIcon(null, icon, 0, 0)
    } finally { icon.dispose() }
    line(heading, header.x + px(24), header.centerY.toInt(), header.width - px(26),
        font.deriveFont(Font.BOLD), Style.foreground)
    frame.counter?.let { box ->
        val w = g.getFontMetrics(small).stringWidth(pageNumber).coerceAtMost(box.width)
        line(pageNumber, box.x + (box.width - w) / 2, box.centerY.toInt(), w, small, Style.muted)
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
