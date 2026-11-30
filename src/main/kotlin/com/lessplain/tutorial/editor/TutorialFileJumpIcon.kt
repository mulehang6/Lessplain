package com.lessplain.tutorial.editor

import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import java.awt.BasicStroke
import java.awt.Component
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.geom.Path2D
import javax.swing.Icon

/** 将文件跳转画成指向边界的箭头，与篇内箭头区分。 */
internal enum class TutorialFileJumpIcon(private val previous: Boolean) : Icon {
    PREVIOUS(true),
    NEXT(false);

    override fun getIconWidth() = JBUI.scale(16)
    override fun getIconHeight() = iconWidth

    override fun paintIcon(component: Component?, graphics: Graphics, x: Int, y: Int) {
        val g = graphics.create() as Graphics2D
        try {
            g.translate(x, y)
            g.scale(iconWidth / 16.0, iconHeight / 16.0)
            if (previous) {
                g.translate(16, 0)
                g.scale(-1.0, 1.0)
            }
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.color = UIUtil.getLabelForeground()
            g.stroke = BasicStroke(1.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
            g.draw(Path2D.Double().apply {
                moveTo(3.5, 3.5)
                lineTo(8.0, 8.0)
                lineTo(3.5, 12.5)
                moveTo(12.0, 3.0)
                lineTo(12.0, 13.0)
            })
        } finally {
            g.dispose()
        }
    }
}
