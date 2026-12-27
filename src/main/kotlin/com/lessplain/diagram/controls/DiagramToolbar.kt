package com.lessplain.diagram.controls

import com.intellij.openapi.util.text.HtmlChunk
import com.lessplain.ui.components.UnderstandingUiStyle
import java.awt.Dimension
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.geom.RoundRectangle2D
import javax.swing.Icon
import javax.swing.JPanel

/** 一组命令共用一层不透明底色，单个按钮只绘制悬停、按下和键盘焦点。 */
internal open class DiagramToolbar : JPanel(null) {
    companion object {
        const val BUTTON_SIZE = 32
        const val GAP = 1
        const val INSET = 12
    }

    init { isOpaque = false }

    fun button(icon: Icon, label: String, action: () -> Unit): DiagramIconButton = DiagramIconButton(icon, quiet = true).apply {
        toolTipText = HtmlChunk.text(label).toString()
        accessibleContext.accessibleName = label
        preferredSize = Dimension(BUTTON_SIZE, BUTTON_SIZE)
        addActionListener { action() }
    }

    override fun paintComponent(graphics: Graphics) {
        val g = graphics.create() as Graphics2D
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            val arc = UnderstandingUiStyle.NODE_ARC.toDouble()
            val shape = RoundRectangle2D.Double(0.5, 0.5, width - 1.0, height - 1.0, arc, arc)
            g.color = UnderstandingUiStyle.toolbar
            g.fill(shape)
            g.color = UnderstandingUiStyle.toolbarBorder
            g.draw(shape)
        } finally {
            g.dispose()
        }
    }
}
