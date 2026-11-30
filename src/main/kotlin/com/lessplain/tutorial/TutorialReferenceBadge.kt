package com.lessplain.tutorial

import com.intellij.ui.JBColor
import com.intellij.util.ui.JBUI
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Component
import java.awt.FlowLayout
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.geom.Path2D
import javax.swing.Icon
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JScrollPane

/** 对勾表示本行被引用，数字表示收起的行下面还有引用。 */
internal class TutorialReferenceBadges : JPanel(FlowLayout(FlowLayout.TRAILING, JBUI.scale(4), 0)) {
    internal val direct = JLabel(ReferenceCheckIcon).apply { accessibleContext.accessibleName = "已引用" }
    internal val descendants = JLabel()
    private val unreadMark = JLabel(com.lessplain.ui.components.UnreadDotIcon)

    init {
        isOpaque = false
        add(unreadMark)
        add(direct)
        add(descendants)
    }

    fun update(linked: Boolean, hiddenCount: Int, font: Font, foreground: Color, unread: Boolean = false, hiddenUnread: Int = 0) {
        isVisible = linked || hiddenCount > 0 || unread || hiddenUnread > 0
        unreadMark.isVisible = unread || hiddenUnread > 0
        unreadMark.text = if (hiddenUnread > 0) "$hiddenUnread 项未读" else ""
        unreadMark.font = font
        unreadMark.foreground = foreground
        direct.isVisible = linked
        descendants.isVisible = hiddenCount > 0
        descendants.text = "内有 ${hiddenCount} 项"
        descendants.accessibleContext.accessibleName = "下级有 ${hiddenCount} 项引用"
        descendants.font = font
        descendants.foreground = foreground
    }
}

/** 滚动条在视口内浮动时也保留宽度，避免布局或悬停变化时盖住行尾。 */
internal fun scrollbarGutterWidth(scroll: JScrollPane): Int {
    val bar = scroll.verticalScrollBar
    val viewport = scroll.viewport
    if (viewport.width <= 0) return bar.preferredSize.width
    val viewportRight = viewport.x + viewport.width
    val outside = (scroll.width - viewportRight - scroll.insets.right).coerceAtLeast(0)
    val overlap = if (bar.isVisible) (viewportRight - bar.x).coerceIn(0, bar.width) else 0
    return maxOf(overlap, bar.preferredSize.width - outside)
}

internal fun referenceTooltip(title: String, linked: Boolean, descendants: Collection<String>, detail: String? = null): String {
    val lines = listOfNotNull(title, detail) + (if (linked) listOf("已引用") else emptyList()) +
        (if (descendants.isEmpty()) emptyList() else listOf("下级引用") + descendants)
    return lines.joinToString("<br>", "<html>", "</html>") {
        com.intellij.openapi.util.text.StringUtil.escapeXmlEntities(it)
    }
}

private object ReferenceCheckIcon : Icon {
    private val fill = JBColor(0x225AB1, 0x2A6BCA)

    override fun getIconWidth() = JBUI.scale(17)
    override fun getIconHeight() = iconWidth

    override fun paintIcon(component: Component?, graphics: Graphics, x: Int, y: Int) {
        val g = graphics.create() as Graphics2D
        try {
            g.translate(x, y)
            g.scale(iconWidth / 17.0, iconHeight / 17.0)
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.color = fill
            g.fillOval(0, 0, 17, 17)
            g.color = Color.WHITE
            g.stroke = BasicStroke(1.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
            g.draw(Path2D.Double().apply {
                moveTo(4.5, 8.7)
                lineTo(7.4, 11.4)
                lineTo(12.3, 6.2)
            })
        } finally { g.dispose() }
    }
}
