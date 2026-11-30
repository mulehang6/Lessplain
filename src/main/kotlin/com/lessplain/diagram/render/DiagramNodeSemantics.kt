package com.lessplain.diagram.render

import com.lessplain.ui.components.UnderstandingUiStyle
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Graphics2D
import java.awt.geom.Path2D
import java.awt.geom.Rectangle2D

/** 语义颜色和分叉图标不持有导航或命中状态。 */
internal object DiagramNodeSemantics {
    val successFill get() = UnderstandingUiStyle.successSurface
    val successBorder get() = UnderstandingUiStyle.success
    val failureFill get() = UnderstandingUiStyle.failureSurface
    val failureBorder get() = UnderstandingUiStyle.failure
    val unclassifiedFill get() = UnderstandingUiStyle.neutralSurface
    val unclassifiedBorder get() = UnderstandingUiStyle.border
    val branchColor get() = UnderstandingUiStyle.warning

    fun endFill(outcome: String?): Color = when (outcome) {
        "success" -> successFill
        "failure" -> failureFill
        else -> unclassifiedFill
    }

    fun endBorder(outcome: String?): Color = when (outcome) {
        "success" -> successBorder
        "failure" -> failureBorder
        else -> unclassifiedBorder
    }

    /** 分叉方向固定为从左到右，绘制尺寸在相机变换前跟随标签字体。 */
    fun paintBranch(g: Graphics2D, bounds: Rectangle2D) {
        val icon = g.create() as Graphics2D
        try {
            icon.translate(bounds.x, bounds.y)
            icon.scale(bounds.width, bounds.height)
            icon.color = branchColor
            icon.stroke = BasicStroke(0.095f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
            val path = Path2D.Double().apply {
                moveTo(0.10, 0.5); lineTo(0.38, 0.5)
                lineTo(0.65, 0.20); lineTo(0.90, 0.20)
                moveTo(0.38, 0.5); lineTo(0.65, 0.80); lineTo(0.90, 0.80)
                moveTo(0.76, 0.07); lineTo(0.90, 0.20); lineTo(0.76, 0.33)
                moveTo(0.76, 0.67); lineTo(0.90, 0.80); lineTo(0.76, 0.93)
            }
            icon.draw(path)
        } finally { icon.dispose() }
    }
}
