package com.lessplain.diagram.geometry

import com.lessplain.model.NodeChange
import java.awt.Font

/** 测量和绘制共用断行与基线。两侧各占一行起，换行后仍对齐到文字起点。 */
internal class ChangeText(label: String, change: NodeChange, font: Font, width: Int, branch: Boolean) {
    val heading = font.deriveFont(Font.BOLD)
    val titleInset = DiagramNodeGeometry.textInset(font, branch)
    val signWidth = DiagramTextMetrics.metrics(font).height + 6
    val title = DiagramTextMetrics.lines(label, width - 24 - titleInset, heading)
    val before = change.before?.let { DiagramTextMetrics.lines(it, width - 24 - signWidth, font) }.orEmpty()
    val after = change.after?.let { DiagramTextMetrics.lines(it, width - 24 - signWidth, font) }.orEmpty()
    val bodyTop = 14 + title.size * DiagramTextMetrics.metrics(heading).height + 5
    val rowHeight = DiagramTextMetrics.metrics(font).height + 2
    val height = bodyTop + (before.size + after.size) * rowHeight + 10
}
