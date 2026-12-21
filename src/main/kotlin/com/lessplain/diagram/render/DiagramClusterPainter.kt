package com.lessplain.diagram.render

import com.lessplain.diagram.geometry.DiagramClusterText
import com.lessplain.diagram.geometry.PlacedCluster
import com.lessplain.ui.components.UnderstandingUiStyle
import com.lessplain.ui.questions.QuestionBubbleIcon
import java.awt.BasicStroke
import java.awt.Graphics2D
import java.awt.geom.RoundRectangle2D

internal data class DiagramTitleState(var hovered: String? = null, var pressed: String? = null, var selected: String? = null, var focused: String? = null)

/** 标题带与分组共用外轮廓，保持端口、折叠箭头和标题的原始坐标。 */
internal fun paintClusterFrame(g: Graphics2D, cluster: PlacedCluster) {
    val b = cluster.bounds
    val arc = UnderstandingUiStyle.GROUP_ARC.toDouble()
    val frame = RoundRectangle2D.Double(b.x, b.y, b.width, b.height, arc, arc)
    g.color = UnderstandingUiStyle.group
    g.fill(frame)
    val header = g.create() as Graphics2D
    try {
        header.clip(java.awt.geom.Rectangle2D.Double(b.x, b.y, b.width, cluster.textLayout.height))
        header.color = UnderstandingUiStyle.groupHeader
        header.fill(frame)
    } finally {
        header.dispose()
    }
    g.color = UnderstandingUiStyle.groupBorder
    g.stroke = BasicStroke(1f)
    g.draw(frame)
}

/** 绘制已测量的分组标题及交互反馈。 */
internal fun paintClusterTitle(graphics: Graphics2D, cluster: PlacedCluster, state: DiagramTitleState = DiagramTitleState(), hasQuestion: Boolean = false) {
    val bounds = DiagramClusterText.titleBounds(cluster)
    if (cluster.id == state.hovered || cluster.id == state.selected || cluster.id == state.pressed) {
        val active = cluster.id == state.pressed || cluster.id == state.selected
        graphics.color = if (active) UnderstandingUiStyle.controlPressed else UnderstandingUiStyle.controlHover
        graphics.fillRoundRect((bounds.x - 5).toInt(), (bounds.y - 5).toInt(),
            (bounds.width + 10).toInt(), (bounds.height + 10).toInt(), 8, 8)
    }
    paintFoldArrow(graphics, cluster, collapsed = false)
    val text = cluster.textLayout
    var baseline = bounds.y
    graphics.font = DiagramClusterText.titleFont
    graphics.color = UnderstandingUiStyle.foreground
    val titleAscent = graphics.fontMetrics.ascent
    text.titleLines.forEach { line ->
        val x = cluster.bounds.centerX - 14 - graphics.fontMetrics.stringWidth(line) / 2.0
        graphics.drawString(line, x.toFloat(), (baseline + titleAscent).toFloat())
        baseline += text.titleLineHeight
    }
    if (cluster.id == state.hovered || cluster.id == state.focused) {
        if (hasQuestion) {
            val question = DiagramClusterText.questionBounds(cluster)
            QuestionBubbleIcon.paintIcon(null, graphics, question.x.toInt() + 4, question.y.toInt() + 4)
        }
        val edit = DiagramClusterText.editBounds(cluster)
        val x = edit.x.toInt() + 6
        val y = edit.y.toInt() + 6
        graphics.stroke = java.awt.BasicStroke(1.5f)
        graphics.drawLine(x, y + 11, x + 10, y + 1)
        graphics.drawLine(x + 3, y + 13, x + 13, y + 3)
        graphics.drawLine(x + 10, y + 1, x + 13, y + 3)
        graphics.drawLine(x, y + 11, x, y + 14)
        graphics.drawLine(x, y + 14, x + 3, y + 13)
    }
}

/** 收起后遮罩仍在同一位置画展开箭头。 */
internal fun paintFoldArrow(graphics: Graphics2D, cluster: PlacedCluster, collapsed: Boolean) {
    val bounds = DiagramClusterText.foldBounds(cluster)
    val g = graphics.create() as Graphics2D
    try {
        g.translate(bounds.centerX, bounds.centerY)
        if (collapsed) g.rotate(-Math.PI / 2)
        g.color = UnderstandingUiStyle.foreground
        g.stroke = java.awt.BasicStroke(1.7f, java.awt.BasicStroke.CAP_ROUND, java.awt.BasicStroke.JOIN_ROUND)
        g.drawPolyline(intArrayOf(-5, 0, 5), intArrayOf(-2, 3, -2), 3)
    } finally { g.dispose() }
}
