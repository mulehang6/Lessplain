package com.lessplain.ide.inlay

import com.intellij.util.ui.JBUI
import com.lessplain.ui.components.UnderstandingUiStyle
import java.awt.BasicStroke
import java.awt.Component
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import javax.swing.Icon

/** 双箭头跨主题，单箭头在当前主题内移动。 */
internal class TopicArrow(private val forward: Boolean) : Icon {
    override fun getIconWidth() = JBUI.scale(16)
    override fun getIconHeight() = iconWidth

    override fun paintIcon(c: Component?, graphics: Graphics, x: Int, y: Int) {
        val g = graphics.create() as Graphics2D
        try {
            g.translate(x, y)
            g.scale(iconWidth / 16.0, iconHeight / 16.0)
            if (!forward) {
                g.translate(16, 0)
                g.scale(-1.0, 1.0)
            }
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.color = if (c?.isEnabled == false) UnderstandingUiStyle.disabledForeground else UnderstandingUiStyle.controlForeground
            g.stroke = BasicStroke(1.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
            for (start in intArrayOf(3, 9)) {
                g.drawPolyline(intArrayOf(start, start + 4, start), intArrayOf(4, 8, 12), 3)
            }
        } finally {
            g.dispose()
        }
    }
}
