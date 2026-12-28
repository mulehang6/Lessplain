package com.lessplain.ui.components.popup

import com.intellij.util.ui.JBUI
import com.lessplain.ui.components.UnderstandingUiStyle as Theme
import java.awt.BasicStroke
import java.awt.Dimension
import java.awt.FontMetrics
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import javax.swing.AbstractButton
import javax.swing.JComponent
import javax.swing.SwingConstants
import javax.swing.plaf.basic.BasicButtonUI

/** 画布菜单和提问操作共用行高、悬停底色和选中标记。状态与键盘行为仍由 Swing 控件管理。 */
internal object PopupRow {
    const val PADDING = 4
    const val ICON_GAP = 6
    const val LEFT = 8
    const val RIGHT = 26

    fun height(metrics: FontMetrics) = maxOf(JBUI.scale(24), metrics.height + JBUI.scale(6))

    fun paint(
        graphics: Graphics, width: Int, height: Int, active: Boolean, highlighted: Boolean,
        check: Boolean = active, pressed: Boolean = false,
    ) {
        if (!active && !highlighted && !pressed) return
        val g = graphics.create() as Graphics2D
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.color = when {
                pressed -> Theme.controlPressed
                active && highlighted -> Theme.graphSelectionHalo
                active -> Theme.graphSelectionSurface
                else -> Theme.controlHover
            }
            val pad = JBUI.scale(1)
            val arc = JBUI.scale(10)
            g.fillRoundRect(0, pad, width, height - 2 * pad, arc, arc)
            if (check) {
                g.color = Theme.detailTitleForeground
                g.stroke = BasicStroke(JBUI.scale(2).toFloat(), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                g.translate(width - JBUI.scale(13), height / 2)
                g.drawPolyline(intArrayOf(-JBUI.scale(4), -JBUI.scale(1), JBUI.scale(5)),
                    intArrayOf(0, JBUI.scale(3), -JBUI.scale(3)), 3)
            }
        } finally { g.dispose() }
    }

    fun style(button: AbstractButton, menu: Boolean = false, primary: Boolean = false) {
        button.setUI(object : BasicButtonUI() {
            override fun paint(g: Graphics, c: JComponent) {
                val active = button.isEnabled && (primary || button.isSelected)
                val state = button.model
                PopupRow.paint(g, c.width, c.height, active, c.hasFocus() || state.isRollover,
                    menu && active, state.isArmed && state.isPressed)
                super.paint(g, c)
            }

            override fun getPreferredSize(c: JComponent): Dimension {
                val size = super.getPreferredSize(c)
                return Dimension(size.width, maxOf(size.height, PopupRow.height(c.getFontMetrics(c.font))))
            }
        })
        button.apply {
            isOpaque = false
            isContentAreaFilled = false
            isBorderPainted = false
            isFocusPainted = false
            isRolloverEnabled = true
            iconTextGap = JBUI.scale(ICON_GAP)
            horizontalAlignment = if (menu) SwingConstants.LEFT else SwingConstants.CENTER
            border = when {
                menu -> JBUI.Borders.empty(0, LEFT, 0, RIGHT)
                text.isNullOrEmpty() -> JBUI.Borders.empty(0, PADDING)
                else -> JBUI.Borders.empty(0, 10)
            }
            fun updateInk() {
                foreground = when {
                    !isEnabled -> Theme.disabledForeground
                    primary || isSelected -> Theme.detailTitleForeground
                    else -> Theme.foreground
                }
            }
            addChangeListener { updateInk() }
            updateInk()
        }
    }
}
