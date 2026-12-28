package com.lessplain.diagram.controls.popup

import com.intellij.util.ui.JBUI
import com.lessplain.diagram.CanvasLayers
import com.lessplain.diagram.controls.CanvasToolIcon
import com.lessplain.diagram.controls.DiagramHierarchyItem
import java.awt.Font
import java.awt.event.ActionEvent
import java.awt.event.MouseEvent
import java.awt.image.BufferedImage
import javax.swing.JLabel
import javax.swing.JScrollPane
import javax.swing.SwingUtilities
import javax.swing.UIManager
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class DiagramHierarchyPanelTest {
    @Test fun `current marker is separate from title and indentation uses row geometry`() {
        SwingUtilities.invokeAndWait {
            var selected = -1
            val entries = listOf(DiagramHierarchyItem("理解标题", 0, 20, false),
                DiagramHierarchyItem("<html>中文 & 引号", 2, 40, true))
            val panel = DiagramHierarchyPanel(entries) { selected = it }
            try {
                assertEquals(1, panel.list.selectedIndex)
                assertEquals("理解层级", panel.list.accessibleContext.accessibleName)
                val renderer = panel.list.cellRenderer
                val row = renderer.getListCellRendererComponent(panel.list, entries[1], 1, true, true) as JLabel
                assertEquals(entries[1].title, row.text)
                assertEquals("${entries[1].title}，当前", row.accessibleContext.accessibleName)
                assertEquals(true, row.getClientProperty("html.disable"))
                assertEquals(panel.list, panel.components.single())
                assertTrue(panel.preferredSize.width < JBUI.scale(320))
                assertTrue(panel.list.fixedCellHeight < JBUI.scale(32))
                val childInset = row.insets.left
                renderer.getListCellRendererComponent(panel.list, entries[0], 0, false, false)
                assertTrue(childInset > row.insets.left)
                assertEquals(entries[0].title, row.accessibleContext.accessibleName)
                panel.list.actionMap.get("choose-level").actionPerformed(ActionEvent(panel.list, 0, "ENTER"))
                assertEquals(1, selected)
                panel.list.setSize(400, 200)
                panel.list.doLayout()
                val bounds = panel.list.getCellBounds(1, 1)
                val event = MouseEvent(panel.list, MouseEvent.MOUSE_MOVED, 0, 0, bounds.x + 1, bounds.y + 1, 0, false)
                val tip = requireNotNull(panel.list.getToolTipText(event))
                assertTrue(tip.contains("&lt;html&gt;"))
                assertTrue(tip.contains("&amp;"))
                panel.list.dispatchEvent(MouseEvent(panel.list, MouseEvent.MOUSE_CLICKED, 0, 0,
                    1, 190, 1, false, MouseEvent.BUTTON1))
                assertEquals(1, selected, "空白处不能猜选最后一项")
            } finally { panel.close() }
        }
    }

    @Test fun `perspective menu keeps the check on the current row when another row is highlighted`() {
        SwingUtilities.invokeAndWait {
            val entries = CanvasLayers.modes.mapIndexed { i, name -> DiagramHierarchyItem(name, 0, i, i == 3) }
            var choice = -1
            val panel = DiagramHierarchyPanel(entries, menu = NavigationMenu.PERSPECTIVES) { choice = it }
            panel.use {
                val list = panel.list
                assertEquals("视角", list.accessibleContext.accessibleName)
                assertEquals(3, list.selectedIndex)
                assertTrue(panel.preferredSize.width < JBUI.scale(160))
                assertTrue(list.fixedCellHeight < JBUI.scale(32))
                assertEquals(list, panel.components.single())
                list.setSize(panel.preferredSize.width - panel.insets.left - panel.insets.right, list.fixedCellHeight * 4)
                list.selectedIndex = 1
                entries.forEachIndexed { index, entry ->
                    val row = list.cellRenderer.getListCellRendererComponent(list, entry, index, index == 1, false) as JLabel
                    assertEquals(CanvasToolIcon.mode(entry.title), row.icon)
                    assertEquals(entry.current, row.accessibleContext.accessibleName.endsWith("，当前"))
                    assertTrue(row.preferredSize.width <= list.width)
                    row.setSize(list.width, list.fixedCellHeight)
                    val image = BufferedImage(row.width, row.height, BufferedImage.TYPE_INT_ARGB)
                    val g = image.createGraphics()
                    try { row.paint(g) } finally { g.dispose() }
                    val check = (row.width - JBUI.scale(21) until row.width - JBUI.scale(5)).any { x ->
                        (0 until row.height).any { y -> image.getRGB(x, y) == row.foreground.rgb }
                    }
                    assertEquals(entry.current, check)
                }
                assertEquals(-1, choice)
                val cell = list.getCellBounds(1, 1)
                list.dispatchEvent(MouseEvent(list, MouseEvent.MOUSE_CLICKED, 0, 0,
                    cell.x + 12, cell.y + 12, 1, false, MouseEvent.BUTTON1))
                assertEquals(1, choice)
            }
        }
    }

    @Test fun `short group menus fit every row without a scroll pane and long menus stay navigable`() {
        SwingUtilities.invokeAndWait {
            for (count in listOf(2, 8, 9)) {
                val entries = List(count) { DiagramHierarchyItem("分支决策", 0, it, it == count - 1) }
                DiagramHierarchyPanel(entries, menu = NavigationMenu.CLUSTERS) {}.use { panel ->
                    panel.setSize(panel.preferredSize)
                    panel.doLayout()
                    assertTrue(panel.width < JBUI.scale(190))
                    assertEquals(count - 1, panel.list.selectedIndex)
                    if (count <= 8) {
                        assertEquals(panel.list, panel.components.single())
                        assertEquals(count * panel.list.fixedCellHeight, panel.list.height)
                        val last = panel.list.getCellBounds(count - 1, count - 1)
                        assertTrue(last.maxY <= panel.list.height)
                    } else {
                        val scroll = panel.components.single() as JScrollPane
                        scroll.doLayout()
                        assertTrue(scroll.verticalScrollBar.isVisible)
                    }
                }
            }
        }
    }

    @Test fun `long tree is scrollable width bounded and live fonts release listeners`() {
        val original = UIManager.getFont("Label.font")
        var panel: DiagramHierarchyPanel? = null
        var defaultsBefore = 0
        var managerBefore = 0
        try {
            SwingUtilities.invokeAndWait {
                defaultsBefore = UIManager.getDefaults().propertyChangeListeners.size
                managerBefore = UIManager.getPropertyChangeListeners().size
                panel = DiagramHierarchyPanel((0..20).map {
                    DiagramHierarchyItem("很长的层级标题".repeat(40), it, it, it == 16)
                }) { }
                val current = kotlin.test.assertNotNull(panel)
                val scroll = current.components.filterIsInstance<JScrollPane>().single()
                assertTrue(current.preferredSize.width <= com.intellij.util.ui.JBUI.scale(328))
                assertEquals(current.list.fixedCellHeight * 8, scroll.preferredSize.height)
                UIManager.put("Label.font", Font(Font.DIALOG, Font.PLAIN, 23))
            }
            SwingUtilities.invokeAndWait {
                val current = kotlin.test.assertNotNull(panel)
                assertEquals(23, current.list.font.size)
                val row = current.list.cellRenderer.getListCellRendererComponent(current.list,
                    current.list.model.getElementAt(16), 16, true, false) as JLabel
                row.setSize(400, current.list.fixedCellHeight)
                row.doLayout()
                val image = BufferedImage(row.width, row.height, BufferedImage.TYPE_INT_ARGB)
                val g = image.createGraphics()
                try { row.paint(g) } finally { g.dispose() }
                assertTrue((0 until row.height).any { y -> (0 until row.width).any { x -> image.getRGB(x, y) != 0 } })
                current.close()
                assertEquals(defaultsBefore, UIManager.getDefaults().propertyChangeListeners.size)
                assertEquals(managerBefore, UIManager.getPropertyChangeListeners().size)
            }
        } finally {
            SwingUtilities.invokeAndWait { panel?.close(); UIManager.put("Label.font", original) }
        }
    }
}
