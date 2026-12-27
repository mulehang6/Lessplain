package com.lessplain.diagram.controls

import com.lessplain.diagram.CanvasLayers
import com.lessplain.ui.components.UnderstandingUiStyle as Theme
import java.awt.BasicStroke
import java.awt.Component
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import javax.swing.AbstractButton
import javax.swing.Icon

/** 与缩放工具共用 16px 线框。开关使用主题强调色，视角图标展示当前分组方式。 */
internal enum class CanvasToolIcon : Icon {
    HANDLE, STORY, DIRECTORY, FILE, ROLE, FOLD, EXPAND, LINKS, MAP, AUTO;

    override fun getIconWidth() = 16
    override fun getIconHeight() = 16

    override fun paintIcon(c: Component?, graphics: Graphics, x: Int, y: Int) {
        val g = graphics.create() as Graphics2D
        try {
            g.translate(x, y)
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.stroke = BasicStroke(1.45f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
            g.color = when {
                c?.isEnabled == false -> Theme.disabledForeground
                c is javax.swing.JLabel -> c.foreground
                (c as? AbstractButton)?.isSelected == true -> Theme.detailTitleForeground
                else -> Theme.controlForeground
            }
            fun path(vararg xy: Int) {
                for (i in 2 until xy.size step 2) g.drawLine(xy[i - 2], xy[i - 1], xy[i], xy[i + 1])
            }
            when (this) {
                HANDLE -> {
                    path(8, 4, 4, 8, 8, 12)
                    path(13, 4, 9, 8, 13, 12)
                }
                STORY -> {
                    g.drawOval(1, 1, 4, 4)
                    g.drawOval(1, 10, 4, 4)
                    path(5, 3, 10, 3, 10, 8, 3, 8, 3, 10)
                }
                DIRECTORY -> {
                    path(8, 13, 1, 13, 1, 3, 5, 3, 7, 5, 14, 5, 14, 9)
                    if (c !is AbstractButton) path(8, 13, 14, 13, 14, 9)
                }
                FILE -> {
                    path(9, 14, 2, 14, 2, 1, 9, 1, 13, 5, 13, 9)
                    path(9, 1, 9, 5, 13, 5)
                    if (c !is AbstractButton) path(13, 9, 13, 14, 9, 14)
                }
                ROLE -> {
                    g.drawOval(1, 6, 4, 4)
                    path(5, 8, 8, 8, 8, 3, 11, 3)
                    path(8, 8, 8, 13)
                    g.drawRect(11, 1, 4, 4)
                }
                FOLD, EXPAND -> {
                    path(2, 8, 14, 8)
                    val tip = if (this == FOLD) 6 else 1
                    val tail = 7 - tip
                    path(5, tail, 8, tip, 11, tail)
                    path(5, 16 - tail, 8, 16 - tip, 11, 16 - tail)
                }
                LINKS -> {
                    g.drawRoundRect(1, 1, 5, 5, 2, 2)
                    g.drawRoundRect(10, 10, 5, 5, 2, 2)
                    path(6, 3, 12, 3, 12, 7)
                    path(10, 13, 4, 13, 4, 9)
                }
                MAP -> {
                    g.drawRoundRect(1, 2, 14, 12, 3, 3)
                    g.drawRect(4, 5, 6, 5)
                    path(10, 8, 12, 8)
                }
                AUTO -> {
                    g.drawOval(1, 1, 10, 10)
                    path(10, 10, 15, 15)
                    path(4, 4, 6, 6, 8, 4)
                    path(4, 9, 6, 7, 8, 9)
                }
            }
            if (this in STORY..ROLE && c is AbstractButton) path(11, 12, 13, 14, 15, 12)
        } finally {
            g.dispose()
        }
    }

    companion object {
        fun mode(name: String) = when (name) {
            CanvasLayers.DEFAULT_MODE -> STORY
            "目录" -> DIRECTORY
            "文件" -> FILE
            else -> ROLE
        }
    }
}
