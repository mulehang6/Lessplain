package com.lessplain.tutorial.catalog

import com.intellij.util.ui.JBUI
import com.lessplain.tutorial.TutorialReferenceBadges
import java.awt.BorderLayout
import java.awt.Component
import java.awt.Dimension
import javax.swing.Icon
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JTree
import javax.swing.plaf.basic.BasicTreeUI
import javax.swing.tree.DefaultMutableTreeNode
import javax.swing.tree.TreeCellRenderer

internal data class CatalogRowPresentation(
    val title: String, val icon: Icon?, val linked: Boolean, val hiddenCount: Int = 0,
    val unread: Boolean = false, val hiddenUnread: Int = 0,
)

/** 在原生树缩进之后铺满剩余宽度，给右侧标记留位置，标题由 JLabel 省略。 */
internal class TutorialCatalogRowRenderer(
    private val contentWidth: () -> Int,
    private val present: (Any?, expanded: Boolean) -> CatalogRowPresentation,
) :
    JPanel(BorderLayout(JBUI.scale(6), 0)), TreeCellRenderer {
    private val title = JLabel().apply { putClientProperty("html.disable", true) }
    private val markers = TutorialReferenceBadges()
    private var availableWidth = 0

    init {
        isOpaque = false
        add(title, BorderLayout.CENTER)
        add(markers, BorderLayout.EAST)
    }

    override fun getPreferredSize(): Dimension = super.getPreferredSize().apply {
        if (availableWidth > 0) width = availableWidth
    }

    override fun getTreeCellRendererComponent(
        tree: JTree, value: Any?, selected: Boolean, expanded: Boolean, leaf: Boolean, row: Int, hasFocus: Boolean,
    ): Component {
        val state = present(value, expanded)
        val color = if (selected) javax.swing.UIManager.getColor("Tree.selectionForeground") ?: tree.foreground else tree.foreground
        title.text = state.title
        title.icon = state.icon
        title.font = tree.font
        title.foreground = color
        markers.update(state.linked, state.hiddenCount, tree.font, color, state.unread, state.hiddenUnread)
        val status = when {
            state.unread && state.hiddenUnread > 0 -> "，未读，另有 ${state.hiddenUnread} 项下级未读"
            state.unread -> "，未读"
            state.hiddenUnread > 0 -> "，${state.hiddenUnread} 项下级未读"
            else -> ""
        }
        getAccessibleContext().accessibleName = state.title + status
        val ui = tree.ui as? BasicTreeUI
        val indent = if (ui == null) JBUI.scale(18) else ui.leftChildIndent + ui.rightChildIndent
        val depth = (value as? DefaultMutableTreeNode)?.level ?: 0
        val width = contentWidth()
        availableWidth = if (width <= 0) 0
        else (width - tree.insets.left - tree.insets.right - depth * indent - JBUI.scale(10)).coerceAtLeast(1)
        return this
    }
}
