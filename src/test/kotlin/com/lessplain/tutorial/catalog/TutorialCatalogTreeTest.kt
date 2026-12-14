package com.lessplain.tutorial.catalog

import com.lessplain.tutorial.TutorialContext
import com.lessplain.tutorial.TutorialMcpFixture
import com.lessplain.tutorial.TutorialReferenceBadges
import com.lessplain.tutorial.TutorialResourceState
import com.lessplain.tutorial.scrollbarGutterWidth
import javax.swing.tree.DefaultMutableTreeNode
import javax.swing.tree.TreePath
import kotlin.test.*
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Test

class TutorialCatalogTreeTest {
    @Test
    fun `nested catalog renders canonical references and a file activation stays in the directory`() {
        TutorialMcpFixture("TutorialCatalogTree").use { fixture ->
            fixture.source()
            val context = fixture.call("lessplain_context", buildJsonObject { put("question", "三遍阅读") })["contextId"]!!.jsonPrimitive.content
            val id = fixture.call("lessplain_tutorial_create", buildJsonObject {
                put("contextId", context); put("title", "第一遍"); put("markdown", "同一份正文")
            })["tutorial"]!!.jsonObject["id"]!!.jsonPrimitive.content
            fixture.onEdt {
                val catalog = fixture.tutorials.catalog
                catalog.placeNew(id, "第一遍", listOf("Agent 流程", "基础"))
                val alternate = catalog.createFolder(null, "另一条阅读路线")
                catalog.place(id, "第一遍", alternate.id)
                var opened = 0
                val host = com.lessplain.ui.UnderstandingPanel(fixture.graphs)
                val panel = TutorialCatalogTree(fixture.tutorials) { opened++ }
                try {
                    panel.refresh(fixture.tutorials.store.list())
                    val root = panel.tree.model.root as DefaultMutableTreeNode
                    assertEquals(2, root.childCount)
                    val course = root.getChildAt(0) as DefaultMutableTreeNode
                    val path = TreePath(course.path)
                    panel.tree.selectionPath = path
                    panel.openSelection()
                    assertTrue(panel.tree.isExpanded(path))
                    val chapter = course.getChildAt(0) as DefaultMutableTreeNode
                    val first = chapter.getChildAt(0) as DefaultMutableTreeNode
                    assertEquals("第一遍", first.userObject.toString())
                    panel.tree.selectionPath = TreePath(first.path)
                    val bounds = panel.tree.getPathBounds(TreePath(first.path))!!
                    fun click(count: Int, y: Int = bounds.y + 5) = panel.tree.dispatchEvent(java.awt.event.MouseEvent(panel.tree, java.awt.event.MouseEvent.MOUSE_CLICKED, 0, 0, bounds.x + 5, y, count, false, java.awt.event.MouseEvent.BUTTON1))
                    click(1)
                    assertEquals(0, opened, "单击只选中，不打开教程")
                    click(2)
                    assertEquals(0, opened)
                    click(2, panel.tree.preferredSize.height + 50)
                    assertEquals(0, opened, "双击空白不能打开选中的教程")
                    panel.openSelection()
                    assertEquals(0, opened)
                    assertEquals(1, fixture.tutorials.store.list().size)
                    catalog.rename((catalog.snapshot().first { it.title == "基础" }).id, "入门")
                    panel.refresh(fixture.tutorials.store.list())
                    assertEquals("第一遍", (panel.tree.selectionPath!!.lastPathComponent as DefaultMutableTreeNode).userObject.toString())
                    assertEquals("同一份正文", fixture.tutorials.document(id).text)
                } finally { panel.close(); com.intellij.openapi.util.Disposer.dispose(host) }
            }
        }
    }
    @Test fun `reference picker selects folder file and step without leaving the current page`() {
        TutorialMcpFixture("TutorialCatalogReferencePicker").use { fixture ->
            fixture.tutorials.store.saveContext(TutorialContext("ctx_pick", "引用", emptyList()))
            val tutorial = fixture.tutorials.create("ctx_pick", "组织教程",
                "<!-- lessplain:step first -->\n\n## 第一步\n\n正文\n\n<!-- lessplain:step second -->\n\n## 第二步\n\n正文",
                TutorialResourceState())
            fixture.onEdt {
                fixture.graphs.showHistory()
                val service = fixture.tutorials
                val folder = service.catalog.createFolder(null, "资料")
                service.catalog.place(tutorial.id, tutorial.title, folder.id)
                val initial = service.catalogSession.state
                val picked = mutableListOf<com.lessplain.storage.TutorialReferenceTarget>()
                val picker = TutorialCatalogTree(service, TutorialCatalogSession({ null }, {}), picked::add) { error("选择目标时不能打开教程") }
                try {
                    picker.refresh(service.store.list())
                    val root = picker.tree.model.root as DefaultMutableTreeNode
                    val folderNode = root.getChildAt(0) as DefaultMutableTreeNode
                    val fileNode = folderNode.getChildAt(0) as DefaultMutableTreeNode
                    val stepNode = fileNode.getChildAt(0) as DefaultMutableTreeNode
                    listOf(folderNode, fileNode, stepNode).forEach {
                        picker.tree.selectionPath = TreePath(it.path)
                        picker.openSelection()
                    }
                    val kinds = com.lessplain.storage.TutorialReferenceKind.entries
                    assertEquals(kinds, picked.map { it.kind })
                    assertEquals(listOf(folder.id, tutorial.id, tutorial.id), picked.map { it.id })
                    assertEquals("first", picked.last().stepId)
                    val tree = picker.tree
                    tree.setSize(180, 240)
                    picker.setLinkedTargets(setOf(picked[1], picked[2], picked[2].copy(stepId = "second")))
                    val filePath = TreePath(fileNode.path)
                    val folderPath = TreePath(folderNode.path)
                    fun render(node: DefaultMutableTreeNode, expanded: Boolean): TutorialReferenceBadges {
                        val row = tree.cellRenderer.getTreeCellRendererComponent(tree, node, true, expanded, node.isLeaf, 0, true)
                            as javax.swing.JPanel
                        row.setSize(row.preferredSize)
                        row.doLayout()
                        return row.components.filterIsInstance<TutorialReferenceBadges>().single().apply { doLayout() }
                    }
                    tree.collapsePath(folderPath)
                    val folderBadges = render(folderNode, expanded = false)
                    assertFalse(folderBadges.direct.isVisible)
                    assertEquals("内有 3 项", folderBadges.descendants.text)
                    tree.expandPath(folderPath)
                    tree.collapsePath(filePath)
                    val fileBadges = render(fileNode, expanded = false)
                    assertTrue(fileBadges.direct.isVisible)
                    assertEquals("内有 2 项", fileBadges.descendants.text)
                    val bounds = assertNotNull(tree.getPathBounds(filePath))
                    val tooltip = tree.getToolTipText(java.awt.event.MouseEvent(tree, java.awt.event.MouseEvent.MOUSE_MOVED,
                        0, 0, bounds.x + 1, bounds.y + 1, 0, false))
                    assertContains(assertNotNull(tooltip), "第一步")
                    assertContains(tooltip, "第二步")
                    assertFalse(render(fileNode, expanded = true).descendants.isVisible)
                    assertTrue(render(stepNode, expanded = false).direct.isVisible)

                    picker.scroll.setSize(180, 120)
                    picker.scroll.viewport.setBounds(0, 0, 180, 120)
                    picker.scroll.verticalScrollBar.setBounds(164, 0, 16, 120)
                    picker.scroll.verticalScrollBar.isVisible = true
                    assertTrue(scrollbarGutterWidth(picker.scroll) >= 16)
                    val badges = render(fileNode, expanded = false)
                    assertTrue(bounds.x + badges.x + badges.width <= picker.scroll.verticalScrollBar.x)
                    picker.scroll.verticalScrollBar.isVisible = false
                    assertTrue(scrollbarGutterWidth(picker.scroll) > 0)
                    assertTrue(tree.scrollableTracksViewportWidth)
                    assertEquals(javax.swing.ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER, picker.scroll.horizontalScrollBarPolicy)
                    assertEquals(initial, service.catalogSession.state)
                    assertEquals(com.lessplain.ide.canvas.PanelPage.HISTORY, fixture.graphs.panelPage)
                    service.catalog.rename(folder.id, "改名")
                    picker.refresh(service.store.list())
                    val refreshed = tree.model.root as DefaultMutableTreeNode
                    val refreshedFile = refreshed.getChildAt(0).getChildAt(0) as DefaultMutableTreeNode
                    assertEquals("内有 2 项", render(refreshedFile, expanded = false).descendants.text)
                    picker.revealReference(picked.last())
                    assertEquals("第一步", picker.tree.selectionPath.lastPathComponent.toString())
                    picker.setLinkedTargets(emptySet())
                    assertFalse(render(refreshedFile, expanded = false).descendants.isVisible)
                    val refreshedStep = refreshedFile.getChildAt(0) as DefaultMutableTreeNode
                    assertFalse(render(refreshedStep, expanded = false).direct.isVisible)
                } finally { picker.close() }
            }
        }
    }

}
