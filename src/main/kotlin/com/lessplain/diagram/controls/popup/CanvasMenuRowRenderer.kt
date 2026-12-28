package com.lessplain.diagram.controls.popup

import com.intellij.util.ui.JBUI
import com.lessplain.diagram.controls.CanvasToolIcon
import com.lessplain.diagram.controls.DiagramHierarchyItem
import com.lessplain.diagram.render.GraphControlIcon
import com.lessplain.diagram.render.GraphControlIconKind
import com.lessplain.ui.components.UnderstandingUiStyle as Theme
import java.awt.BasicStroke
import java.awt.Component
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.ListCellRenderer

/** 当前视角或分组保留紫色对勾，指针和方向键只移动悬停高亮。 */
internal class CanvasMenuRowRenderer(menu: NavigationMenu) : JLabel(), ListCellRenderer<DiagramHierarchyItem> {
    private val groupIcon = if (menu == NavigationMenu.CLUSTERS) GraphControlIcon(GraphControlIconKind.CLUSTERS) else null
    private var active = false
    private var highlighted = false

    init {
        isOpaque = false
        putClientProperty("html.disable", true)
        border = JBUI.Borders.empty(0, 8, 0, 26)
        iconTextGap = JBUI.scale(6)
    }

    override fun getListCellRendererComponent(
        list: JList<out DiagramHierarchyItem>, value: DiagramHierarchyItem,
        index: Int, isSelected: Boolean, cellHasFocus: Boolean,
    ): Component {
        active = value.current
        highlighted = isSelected
        text = value.title
        font = list.font
        icon = groupIcon ?: CanvasToolIcon.mode(value.title)
        foreground = if (active) Theme.detailTitleForeground else Theme.foreground
        getAccessibleContext().accessibleName = if (active) "$text，当前" else text
        return this
    }

    override fun paintComponent(graphics: Graphics) {
        if (active || highlighted) {
            val g = graphics.create() as Graphics2D
            try {
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                g.color = when {
                    active && highlighted -> Theme.graphSelectionHalo
                    active -> Theme.graphSelectionSurface
                    else -> Theme.controlHover
                }
                val pad = JBUI.scale(1)
                val arc = JBUI.scale(10)
                g.fillRoundRect(0, pad, width, height - 2 * pad, arc, arc)
                if (active) {
                    g.color = foreground
                    g.stroke = BasicStroke(JBUI.scale(2).toFloat(), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                    g.translate(width - JBUI.scale(13), height / 2)
                    g.drawPolyline(intArrayOf(-JBUI.scale(4), -JBUI.scale(1), JBUI.scale(5)),
                        intArrayOf(0, JBUI.scale(3), -JBUI.scale(3)), 3)
                }
            } finally { g.dispose() }
        }
        super.paintComponent(graphics)
    }
}
