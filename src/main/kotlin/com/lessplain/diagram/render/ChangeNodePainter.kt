package com.lessplain.diagram.render

import com.lessplain.diagram.geometry.ChangeText
import com.lessplain.diagram.geometry.DiagramNodeGeometry
import com.lessplain.diagram.geometry.PlacedNode
import com.lessplain.model.NodeChange
import com.lessplain.ui.components.UnderstandingUiStyle as Theme
import java.awt.Color
import java.awt.Graphics2D

/** 同一节点上下对照。只给加减标记上色，选中、悬停和分支仍使用画布的原有语义。 */
internal fun paintChange(g: Graphics2D, placed: PlacedNode, change: NodeChange, branch: Boolean) {
    val box = placed.bounds
    val font = g.font
    val text = ChangeText(placed.node.label, change, font, box.width.toInt(), branch)
    val x = box.x.toInt() + 12
    if (branch) DiagramNodeSemantics.paintBranch(g,
        DiagramNodeGeometry.iconBounds(box, font, g.fontMetrics.ascent, g.fontMetrics.descent))
    g.font = text.heading
    val titleMetrics = g.fontMetrics
    text.title.forEachIndexed { index, line ->
        g.drawString(line, x + text.titleInset, box.y.toInt() + 14 + titleMetrics.ascent + index * titleMetrics.height)
    }
    g.font = font
    val metrics = g.fontMetrics
    var y = box.y.toInt() + text.bodyTop
    fun row(lines: List<String>, sign: String, color: Color, ink: Color) {
        if (lines.isEmpty()) return
        val size = metrics.height
        g.color = Theme.alpha(color, 30)
        g.fillRoundRect(x, y, size, size, 6, 6)
        g.color = color
        g.drawString(sign, x + (size - metrics.stringWidth(sign)) / 2, y + metrics.ascent)
        g.color = ink
        for (line in lines) {
            g.drawString(line, x + text.signWidth, y + metrics.ascent)
            y += text.rowHeight
        }
    }
    row(text.before, "−", Theme.failure, Theme.muted)
    row(text.after, "+", Theme.success, Theme.foreground)
}
