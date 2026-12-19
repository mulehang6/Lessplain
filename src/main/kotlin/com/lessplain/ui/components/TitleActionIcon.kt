package com.lessplain.ui.components

import com.intellij.ui.JBColor
import java.awt.BasicStroke
import java.awt.Component
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import javax.swing.Icon

/** 工具窗口标题动作使用的小型主题图标。 */
internal class TitleActionIcon(private val unread: Boolean = false) : Icon {
    override fun getIconWidth(): Int = 20
    override fun getIconHeight(): Int = 20

    override fun paintIcon(component: Component?, graphics: Graphics, x: Int, y: Int) {
        val g = graphics.create() as Graphics2D
        try {
            g.translate(x, y)
            g.scale(1.25, 1.25)
            g.color = component?.foreground ?: JBColor.foreground()
            g.stroke = BasicStroke(1.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            if (unread) { g.color = UnderstandingUiStyle.accent; g.fillOval(1, 0, 5, 5); g.color = component?.foreground ?: JBColor.foreground() }
            g.drawLine(6, 7, 10, 4)
            g.drawLine(6, 9, 10, 12)
            g.drawRoundRect(1, 6, 5, 4, 1, 1)
            g.drawRoundRect(10, 2, 5, 4, 1, 1)
            g.drawRoundRect(10, 10, 5, 4, 1, 1)
        } finally { g.dispose() }
    }
}

/** 菜单与记录条目只显示有无未读，不展示数量。 */
internal object UnreadDotIcon : Icon {
    override fun getIconWidth() = com.intellij.util.ui.JBUI.scale(12)
    override fun getIconHeight() = com.intellij.util.ui.JBUI.scale(12)
    override fun paintIcon(component: Component?, graphics: Graphics, x: Int, y: Int) {
        val g = graphics.create() as Graphics2D
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.color = UnderstandingUiStyle.accent
            val inset = com.intellij.util.ui.JBUI.scale(3)
            g.fillOval(x + inset, y + inset, iconWidth - inset * 2, iconHeight - inset * 2)
        } finally { g.dispose() }
    }
}
