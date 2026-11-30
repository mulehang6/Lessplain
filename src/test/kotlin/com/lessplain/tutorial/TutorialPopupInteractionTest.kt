package com.lessplain.tutorial

import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.ui.popup.JBPopup
import com.lessplain.ide.UnderstandingService
import com.lessplain.ide.uiRead
import com.lessplain.tutorial.annotation.TutorialAnnotationWindows
import com.lessplain.tutorial.annotation.TutorialSelectionActions
import com.lessplain.tutorial.catalog.TutorialLibrary
import com.lessplain.ui.UnderstandingPanel
import java.awt.Component
import java.awt.Container
import java.awt.Point
import java.awt.event.ActionEvent
import java.awt.event.MouseEvent
import javax.swing.JButton
import javax.swing.JPanel
import kotlin.test.*
import org.junit.jupiter.api.Test

class TutorialPopupInteractionTest {
    @Test fun `search shows matching step under its folder and restores the normal expansion`() = fixture { service ->
        val record = service.create("ctx_popup", "目录教程",
            "<!-- lessplain:step one -->\n\n## 开头\n\n只读第一步\n\n<!-- lessplain:step two -->\n\n## 结尾\n\n执行测试",
            TutorialResourceState())
        service.catalog.placeNew(record.id, record.title, listOf("课程", "模块"))
        val library = TutorialLibrary(service.project)
        try {
            val tree = library.catalog.tree
            assertEquals(1, tree.rowCount)
            val picked = tree.getPathForRow(0)
            tree.selectionPath = picked
            library.search.text = "测试"
            assertEquals(listOf("课程", "模块", "目录教程", "结尾"),
                (0 until tree.rowCount).map { tree.getPathForRow(it).lastPathComponent.toString() })
            library.search.textEditor.actionMap["catalog.DOWN"].actionPerformed(ActionEvent(library, 0, "down"))
            assertNotNull(tree.selectionPath)
            library.search.text = ""
            assertEquals(1, tree.rowCount)
            assertEquals("课程", tree.selectionPath.lastPathComponent.toString())
            library.search.text = "目录教程"
            val filePath = tree.getPathForRow(2)
            tree.selectionPath = filePath
            library.catalog.openSelection()
            assertEquals(listOf("开头", "结尾"), (3 until tree.rowCount).map { tree.getPathForRow(it).lastPathComponent.toString() })
        } finally { library.dispose() }
    }

    @Test fun `file double click and enter toggle the structure and the menu opens detail`() = fixture { service ->
        val record = service.create("ctx_popup", "打开教程",
            "<!-- lessplain:step first -->\n\n## 正文", TutorialResourceState())
        val library = TutorialLibrary(service.project)
        val graphs = service.project.getService(UnderstandingService::class.java)
        graphs.showTutorialPage()
        val panel = UnderstandingPanel(graphs)
        var opened = 0
        library.opened = { opened++ }
        try {
            val tree = library.catalog.tree
            tree.setSize(300, 400)
            val path = tree.getPathForRow(0)
            tree.selectionPath = path
            val bounds = assertNotNull(tree.getPathBounds(path))
            tree.dispatchEvent(MouseEvent(tree, MouseEvent.MOUSE_CLICKED, 0, 0, bounds.x + 2, bounds.y + 2, 2, false, MouseEvent.BUTTON1))
            assertTrue(tree.isExpanded(path))
            assertEquals(0, opened)
            tree.actionMap["open"].actionPerformed(ActionEvent(tree, 0, "enter"))
            assertFalse(tree.isExpanded(path))
            val menu = library.catalog.contextMenu()
            assertEquals("打开", menu.first().label)
            menu.first().perform()
            assertEquals(1, opened)
            assertEquals(record.id, panel.tutorialPanel?.tutorialId)
            assertFalse(FileEditorManager.getInstance(service.project).openFiles.filterIsInstance<TutorialVirtualFile>()
                .any { it.tutorialId == record.id })
        } finally { library.dispose(); com.intellij.openapi.util.Disposer.dispose(panel) }
    }

    @Test fun `visible float handles target changes icons menu dismissal and selection lifetime without windows`() = fixture { service ->
        val record = service.create("ctx_popup", "浮条", "中文 Flow", TutorialResourceState())
        service.store.createAnnotation(service.annotationDraft(record.id, 0, 2, "note").copy(text = "笔记"))
        service.store.createAnnotation(service.annotationDraft(record.id, 3, 7, "question").copy(text = "问题"))
        val owner = object : JPanel() { override fun isShowing() = true }
        val windows = TutorialAnnotationWindows(service.project, record.id, service, owner)
        val shown = mutableListOf<JBPopup>()
        val actions = TutorialSelectionActions(service, record.id, windows) { popup, _, _ -> shown += popup }
        try {
            actions.hover(owner, 0, Point())
            assertEquals(1, shown.size)
            val buttons = children(shown.last().content).filterIsInstance<JButton>()
            assertEquals(2, buttons.size)
            assertTrue(buttons.all { it.icon != null && !it.toolTipText.isNullOrBlank() && !it.accessibleContext.accessibleName.isNullOrBlank() })
            assertEquals(setOf("1", ""), buttons.map { it.text.orEmpty() }.toSet())
            assertTrue(buttons.all { it.preferredSize.width <= com.intellij.util.ui.JBUI.scale(44) })
            actions.hover(owner, 1, Point(20, 0))
            assertEquals(1, shown.size, "同一入口移动不应反复重建")
            actions.hover(owner, 4, Point(60, 0))
            assertEquals(2, shown.size)
            assertTrue(shown.first().isDisposed)
            actions.suspendForMenu()
            assertTrue(shown.last().isDisposed)
            actions.beginSelection()
            actions.changed(owner, 0 until 7, Point())
            actions.selectionSettled()
            assertEquals(2, shown.size, "拖选中不弹浮条")
            actions.endSelection(); actions.selectionSettled()
            assertEquals(3, shown.size)
            actions.hover(owner, 1, Point())
            assertEquals(3, shown.size, "主动选区浮条不被悬停替换")
            actions.dismiss()
            actions.changed(owner, 1 until 7, Point(), showPopup = false)
            actions.selectionSettled()
            assertEquals(3, shown.size, "恢复预览选择只同步范围，不重新打开已被 Esc 关闭的浮条")
            assertEquals(1 until 7, actions.selection)
            actions.changed(owner, null, Point())
            assertTrue(shown.last().isDisposed)
        } finally { actions.close(); windows.close() }
    }

    private fun children(component: Component): List<Component> = listOf(component) +
        if (component is Container) component.components.flatMap(::children) else emptyList()

    private fun fixture(test: (TutorialService) -> Unit) {
        TutorialMcpFixture("LessplainPopupEvents").use { fixture ->
            fixture.onEdt { uiRead {
                val service = fixture.tutorials
                service.store.saveContext(TutorialContext("ctx_popup", "测试", emptyList()))
                test(service)
            } }
        }
    }
}
