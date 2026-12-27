package com.lessplain.diagram.controls

import com.lessplain.ui.components.UnderstandingControlPainter
import java.awt.Cursor
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.Insets
import java.awt.geom.Rectangle2D
import javax.swing.BorderFactory
import javax.swing.Icon
import javax.swing.JButton

/** 保留原生 Swing 按钮输入和无障碍能力，外观跟随图表主题。 */
internal class DiagramIconButton(icon: Icon, private val quiet: Boolean = false) : JButton(icon) {
    var iconRotation = 0.0

    init {
        isOpaque = false
        isContentAreaFilled = false
        isBorderPainted = false
        isFocusPainted = false
        isRolloverEnabled = true
        border = BorderFactory.createEmptyBorder()
        margin = Insets(0, 0, 0, 0)
        cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
    }

    override fun paintComponent(graphics: Graphics) {
        val g = graphics.create() as Graphics2D
        try {
            val inset = if (quiet) 2.0 else 0.0
            UnderstandingControlPainter.paintBackground(g,
                Rectangle2D.Double(inset, inset, width - 2 * inset, height - 2 * inset),
                isEnabled, model.isRollover, model.isPressed && model.isArmed, hasFocus(), quiet)
            if (isSelected && isEnabled) {
                g.color = com.lessplain.ui.components.UnderstandingUiStyle.graphSelectionHalo
                g.fillRoundRect(3, 3, width - 6, height - 6, 10, 10)
            }
            if (iconRotation != 0.0) g.rotate(iconRotation, width / 2.0, height / 2.0)
            icon?.let { it.paintIcon(this, g, (width - it.iconWidth) / 2, (height - it.iconHeight) / 2) }
        } finally {
            g.dispose()
        }
    }
}
