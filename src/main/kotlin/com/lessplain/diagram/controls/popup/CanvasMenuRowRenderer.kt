package com.lessplain.diagram.controls.popup

import com.intellij.util.ui.JBUI
import com.lessplain.diagram.controls.CanvasToolIcon
import com.lessplain.diagram.controls.DiagramHierarchyItem
import com.lessplain.diagram.render.GraphControlIcon
import com.lessplain.diagram.render.GraphControlIconKind
import com.lessplain.ui.components.UnderstandingUiStyle as Theme
import com.lessplain.ui.components.popup.PopupRow
import java.awt.Component
import java.awt.Graphics
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.ListCellRenderer

internal fun NavigationMenu.indent(depth: Int) =
    if (this == NavigationMenu.HIERARCHY) JBUI.scale(depth.coerceIn(0, 8) * 12) else 0

/** 当前项保留紫色对勾，指针和方向键只移动悬停高亮。 */
internal class CanvasMenuRowRenderer(private val menu: NavigationMenu) : JLabel(), ListCellRenderer<DiagramHierarchyItem> {
    private val group = GraphControlIcon(GraphControlIconKind.CLUSTERS)
    private val root = GraphControlIcon(GraphControlIconKind.HIERARCHY)
    private val child = GraphControlIcon(GraphControlIconKind.QUESTIONS)
    private var active = false
    private var highlighted = false

    init {
        isOpaque = false
        putClientProperty("html.disable", true)
        iconTextGap = JBUI.scale(PopupRow.ICON_GAP)
    }

    override fun getListCellRendererComponent(
        list: JList<out DiagramHierarchyItem>, value: DiagramHierarchyItem,
        index: Int, isSelected: Boolean, cellHasFocus: Boolean,
    ): Component {
        active = value.current
        highlighted = isSelected
        text = value.title
        font = list.font
        border = javax.swing.BorderFactory.createEmptyBorder(0, JBUI.scale(PopupRow.LEFT) + menu.indent(value.depth),
            0, JBUI.scale(PopupRow.RIGHT))
        icon = when (menu) {
            NavigationMenu.HIERARCHY -> if (value.depth == 0) root else child
            NavigationMenu.CLUSTERS -> group
            NavigationMenu.PERSPECTIVES -> CanvasToolIcon.mode(value.title)
        }
        foreground = if (active) Theme.detailTitleForeground else Theme.foreground
        getAccessibleContext().accessibleName = if (active) "$text，当前" else text
        return this
    }

    override fun paintComponent(graphics: Graphics) {
        PopupRow.paint(graphics, width, height, active, highlighted)
        super.paintComponent(graphics)
    }
}
