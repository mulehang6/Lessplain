package com.lessplain.tutorial

import com.lessplain.ide.uiRead
import org.junit.jupiter.api.Test
import java.awt.event.MouseEvent
import java.awt.image.BufferedImage
import javax.swing.tree.DefaultMutableTreeNode
import javax.swing.tree.TreePath
import kotlin.test.*

class TutorialCatalogStateTest {
    @Test fun `only directory browsing state persists across sessions while search remains session local`() {
        var saved: String? = null
        val session = TutorialCatalogSession({ saved }, { saved = it })
        val state = TutorialCatalogViewState(setOf("folder_a", "folder_b"), "entry_b", "entry_a", 7)
        session.save(state)
        session.search = "临时搜索"
        val reopened = TutorialCatalogSession({ saved }, { saved = it })
        assertEquals(state, reopened.state)
        assertEquals("", reopened.search)
    }

    @Test fun `reconstructed tree preserves collapsed ancestors expanded children selection and scroll anchor`() {
        TutorialMcpFixture("TutorialTreeState").use { fixture ->
            lateinit var original: TutorialCatalogTree
            lateinit var reopened: TutorialCatalogTree
            var selected: String? = null
            fixture.onEdt { uiRead {
                val catalog = fixture.tutorials.catalog
                val parent = catalog.createFolder(null, "父目录")
                val child = catalog.createFolder(parent.id, "子目录")
                catalog.createFolder(child.id, "孙目录")
                repeat(40) { catalog.createFolder(null, "目录 $it") }
                selected = catalog.snapshot().last().id
                fixture.tutorials.catalogSession.save(TutorialCatalogViewState(setOf(child.id), selected, selected, 3))
                original = TutorialCatalogTree(fixture.tutorials) {}
                original.refresh(emptyList())
                original.setSize(420, 140)
                original.doLayout(); original.scroll.doLayout(); original.scroll.viewport.doLayout()
                original.tree.setSize(400, original.tree.preferredSize.height)
            } }
            javax.swing.SwingUtilities.invokeAndWait {}
            // 两次 EDT 交付之间会执行滚动恢复，不使用真实窗口。
            fixture.onEdt {
                val root = original.tree.model.root as DefaultMutableTreeNode
                val parent = root.getChildAt(0) as DefaultMutableTreeNode
                assertFalse(original.tree.isExpanded(TreePath(parent.path)))
                assertEquals("目录 39", original.tree.selectionPath!!.lastPathComponent.toString())
                assertTrue(original.scroll.viewport.viewPosition.y > 0, "恢复前位置=${original.scroll.viewport.viewPosition}，状态=${fixture.tutorials.catalogSession.state}")
                original.saveViewport()
                val state = fixture.tutorials.catalogSession.state
                assertEquals(selected, state.selected)
                assertEquals(state, TutorialCatalogSession(fixture.project).state, "项目属性能在新会话中读回")
                original.close()
                reopened = TutorialCatalogTree(fixture.tutorials) {}
                reopened.refresh(emptyList())
                reopened.setSize(420, 140)
                reopened.doLayout(); reopened.scroll.doLayout(); reopened.scroll.viewport.doLayout()
                reopened.tree.setSize(400, reopened.tree.preferredSize.height)
            }
            javax.swing.SwingUtilities.invokeAndWait {}
            try {
                fixture.onEdt {
                    assertEquals("目录 39", reopened.tree.selectionPath!!.lastPathComponent.toString())
                    assertTrue(reopened.scroll.viewport.viewPosition.y > 0, "恢复后位置=${reopened.scroll.viewport.viewPosition}，状态=${fixture.tutorials.catalogSession.state}，内容高度=${reopened.tree.preferredSize.height}")
                    val root = reopened.tree.model.root as DefaultMutableTreeNode
                    assertFalse(reopened.tree.isExpanded(TreePath((root.getChildAt(0) as DefaultMutableTreeNode).path)))
                    val removed = fixture.tutorials.catalog.snapshot().first { it.title == "目录 39" }
                    fixture.tutorials.catalog.dissolve(removed.id)
                    reopened.refresh(emptyList())
                    assertNull(fixture.tutorials.catalogSession.state.selected)
                }
            } finally { fixture.onEdt { reopened.close() } }
        }
    }

    @Test fun `tree renderer leaves row backgrounds and focus painting to the native tree UI`() {
        TutorialMcpFixture("TutorialTreeColors").use { fixture ->
            fixture.onEdt {
                fixture.tutorials.catalog.createFolder(null, "普通目录")
                val panel = TutorialCatalogTree(fixture.tutorials) {}
                try {
                    panel.refresh(emptyList())
                    assertEquals(0, panel.scroll.border.getBorderInsets(panel.scroll).left)
                    assertNull(panel.scroll.viewportBorder)
                    val node = panel.tree.getPathForRow(0).lastPathComponent
                    for (selected in listOf(false, true)) {
                        val renderer = panel.tree.cellRenderer.getTreeCellRendererComponent(panel.tree, node, selected, false, true, 0, true) as javax.swing.JComponent
                        assertFalse(renderer.isOpaque, "选中、悬停及焦点框不能再由后半段渲染器另画一层")
                        renderer.setSize(350, 30)
                        val image = BufferedImage(350, 30, BufferedImage.TYPE_INT_ARGB)
                        image.createGraphics().let { graphics -> try { renderer.paint(graphics) } finally { graphics.dispose() } }
                        assertEquals(0, image.getRGB(340, 15) ushr 24)
                    }
                    val tree = panel.tree
                    panel.setSize(360, 140)
                    panel.doLayout()
                    panel.scroll.doLayout()
                    panel.scroll.viewport.doLayout()
                    val bounds = assertNotNull(tree.getRowBounds(0))
                    val x = tree.width - 24
                    val y = bounds.y + bounds.height / 2
                    fun background(): Int {
                        val image = BufferedImage(tree.width, tree.height, BufferedImage.TYPE_INT_ARGB)
                        image.createGraphics().let { graphics -> try { tree.paint(graphics) } finally { graphics.dispose() } }
                        return image.getRGB(x, y)
                    }
                    fun mouse(event: Int) =
                        tree.dispatchEvent(MouseEvent(tree, event, 0, 0, x, y, 0, false))

                    val idle = background()
                    mouse(MouseEvent.MOUSE_MOVED)
                    assertNotEquals(idle, background(), "标签右侧也应显示悬停背景")
                    assertTrue(tree.isSelectionEmpty)
                    mouse(MouseEvent.MOUSE_EXITED)
                    assertEquals(idle, background())
                    tree.setSelectionRow(0)
                    val selected = background()
                    mouse(MouseEvent.MOUSE_MOVED)
                    assertEquals(selected, background(), "悬停保留原生选中背景")
                } finally { panel.close() }
            }
        }
    }
}
