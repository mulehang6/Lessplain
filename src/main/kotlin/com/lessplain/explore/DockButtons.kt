package com.lessplain.explore

import java.awt.Component
import java.awt.Dimension
import javax.swing.JButton
import javax.swing.JMenuItem
import javax.swing.JPanel
import javax.swing.JPopupMenu

/** 工具窗收窄时，同一行放不下的动作进入菜单，不能落在面板边界之外。 */
internal class DockButtons(private val items: List<Component>) : JPanel(null) {
    private val extra = button("更多") {
        val menu = JPopupMenu()
        items.filterIsInstance<JButton>().filterNot { it.isVisible }.forEach { item ->
            menu.add(JMenuItem(item.text, item.icon).apply {
                isEnabled = item.isEnabled
                addActionListener { item.doClick(0) }
            })
        }
        menu.show(this, (width - menu.preferredSize.width).coerceAtLeast(0), 0)
    }

    init {
        items.forEach(::add)
        add(extra)
    }

    override fun getPreferredSize() = Dimension(
        items.sumOf { it.preferredSize.width + 3 },
        items.maxOfOrNull { it.preferredSize.height } ?: 0,
    )

    override fun doLayout() {
        val overflow = preferredSize.width > width && items.any { it is JButton }
        val more = if (overflow) extra.preferredSize.width.coerceAtMost(width) else 0
        var x = 0
        val right = (width - more).coerceAtLeast(0)
        var hidden = false
        items.forEachIndexed { index, item ->
            val reserved = items.drop(index + 1).filterNot { it is JButton }.sumOf { it.minimumSize.width + 3 }
            val remaining = (right - x - reserved).coerceAtLeast(0)
            val visible = item !is JButton || (!hidden && remaining >= item.preferredSize.width)
            item.isVisible = visible
            if (visible) {
                val w = item.preferredSize.width.coerceAtMost(remaining)
                item.setBounds(x, 0, w, height)
                x += w + 3
            } else hidden = true
        }
        extra.isVisible = hidden
        if (hidden) extra.setBounds(right, 0, more, height)
    }
}
