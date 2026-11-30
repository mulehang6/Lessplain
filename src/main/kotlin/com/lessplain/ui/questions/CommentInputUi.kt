package com.lessplain.ui.questions

import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.JBUI
import com.lessplain.diagram.controls.DiagramIconButton
import com.lessplain.ui.components.UnderstandingUiStyle
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.geom.RoundRectangle2D
import javax.swing.Icon
import javax.swing.text.JTextComponent

/** 气泡输入只画一个轮廓，避免文本框、视口和滚动容器重复绘制焦点边缘。 */
internal class CommentInputPane(input: JTextComponent) : JBScrollPane(input) {
    init {
        border = JBUI.Borders.empty(3)
        viewportBorder = null
        isOpaque = false
        viewport.background = input.background
        input.border = JBUI.Borders.empty(8)
        horizontalScrollBarPolicy = HORIZONTAL_SCROLLBAR_NEVER
        input.addFocusListener(object : java.awt.event.FocusAdapter() {
            override fun focusGained(e: java.awt.event.FocusEvent) = repaint()
            override fun focusLost(e: java.awt.event.FocusEvent) = repaint()
        })
    }
    override fun paint(graphics: Graphics) {
        val g = graphics.create() as Graphics2D
        try {
            g.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON)
            val shape = RoundRectangle2D.Double(1.0, 1.0, (width - 2).coerceAtLeast(0).toDouble(),
                (height - 2).coerceAtLeast(0).toDouble(), JBUI.scale(10).toDouble(), JBUI.scale(10).toDouble())
            g.color = viewport.background; g.fill(shape)
            g.clip(shape); super.paint(g)
            g.color = if (viewport.view.hasFocus()) UnderstandingUiStyle.accent else UnderstandingUiStyle.border
            g.stroke = java.awt.BasicStroke(JBUI.scale(1).toFloat())
            g.draw(shape)
        } finally { g.dispose() }
    }
}

/** 与理解图悬停按钮共用背景、边框和状态绘制。 */
internal fun commentIconButton(icon: Icon, label: String, action: () -> Unit) = DiagramIconButton(icon).apply {
    preferredSize = JBUI.size(26); minimumSize = preferredSize; maximumSize = preferredSize
    toolTipText = label; accessibleContext.accessibleName = label
    addActionListener { action() }
}
