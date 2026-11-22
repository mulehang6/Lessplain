package com.lessplain.tutorial

import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.util.Disposer
import com.lessplain.ide.PanelPage
import com.lessplain.ide.uiRead
import com.lessplain.model.GraphNode
import com.lessplain.model.UnderstandingGraph
import com.lessplain.ui.UnderstandingPanel
import org.junit.jupiter.api.Test
import kotlin.test.*

class TutorialNavigationTest {
    @Test fun `editor and panel migration retain one document and the current reading session in every mode`() {
        TutorialMcpFixture("TutorialMigration").use { fixture ->
            fixture.tutorials.store.saveContext(TutorialContext("ctx_move", "阅读迁移", emptyList()))
            val record = fixture.tutorials.create("ctx_move", "教材", "<!-- lessplain:step one -->\n第一点。\n\n<!-- lessplain:step two -->\n第二点。", TutorialResourceState())
            lateinit var panel: UnderstandingPanel
            fixture.onEdt { panel = UnderstandingPanel(fixture.graphs) }
            try {
                for (mode in TutorialDisplayMode.entries.filterNot { it == TutorialDisplayMode.STEPS }) {
                    lateinit var migrated: TutorialFileEditor
                    fixture.onEdt { uiRead {
                        fixture.tutorials.navigation.openInPanel(record.id)
                        val view = assertNotNull(panel.explanation).view
                        view.display(TutorialDisplayMode.STEPS)
                        if (view.steps.stepId != "two") view.steps.move(1)
                        view.display(mode)
                        view.editor.caretModel.moveToOffset(8)
                        if (mode == TutorialDisplayMode.EDIT) fixture.tutorials.edit(record.id, fixture.tutorials.store.record(record.id).revision, listOf(TutorialEdit("第一点。", "更新第一点。")))
                        prepareTutorialEditor(fixture.tutorials, record.id)
                        fixture.tutorials.open(record.id)
                        val manager = FileEditorManager.getInstance(fixture.project)
                        val file = manager.openFiles.filterIsInstance<TutorialVirtualFile>().single()
                        val editor = manager.getAllEditors(file).filterIsInstance<TutorialFileEditor>().single()
                        migrated = editor
                        layout(editor.view)
                        assertNull(panel.explanation)
                        assertTrue(view.editor.isDisposed)
                        assertEquals(PanelPage.TUTORIALS, fixture.graphs.panelPage)
                        assertEquals(mode, editor.view.mode)
                        assertEquals("two", editor.view.steps.stepId)
                        assertSame(fixture.tutorials.document(record.id), editor.view.editor.document)
                    } }
                    fixture.onEdt { uiRead {
                        val editor = migrated
                        assertEquals(8, editor.view.editor.caretModel.offset)
                        if (mode == TutorialDisplayMode.EDIT) {
                            val undo = com.intellij.openapi.command.undo.UndoManager.getInstance(fixture.project)
                            assertTrue(undo.isUndoAvailable(editor), "源视图里的修改在迁移后仍可撤销")
                            undo.undo(editor)
                            assertContains(editor.view.editor.document.text, "第一点。")
                            assertFalse(editor.view.editor.document.text.contains("更新第一点。"))
                        }
                        val moveBack = editor.tabActions.getChildren(null).single { it.templatePresentation.text == "移回插件窗口" }
                        moveBack.actionPerformed(AnActionEvent.createEvent(moveBack, DataContext.EMPTY_CONTEXT, null, "TutorialTest", com.intellij.openapi.actionSystem.ActionUiKind.NONE, null))
                        val returned = assertNotNull(panel.explanation).view
                        layout(returned)
                        assertTrue(FileEditorManager.getInstance(fixture.project).openFiles.none { it is TutorialVirtualFile })
                        assertTrue(editor.view.editor.isDisposed)
                        assertEquals(mode, returned.mode)
                        assertEquals("two", returned.steps.stepId)
                        assertEquals(editor.view.steps.followSource, returned.steps.followSource)
                        assertSame(fixture.tutorials.document(record.id), returned.editor.document)
                    } }
                    fixture.onEdt { assertEquals(8, panel.explanation!!.view.editor.caretModel.offset) }
                }
            } finally { fixture.onEdt { Disposer.dispose(panel) } }
        }
    }

    @Test fun `migration restores preview scroll by source position instead of target host old state`() {
        TutorialMcpFixture("TutorialMigrationScroll").use { fixture ->
            fixture.tutorials.store.saveContext(TutorialContext("ctx_scroll_move", "迁移滚动", emptyList()))
            val text = (1..80).joinToString("\n\n") { "第${it}段，保留阅读位置的正文。" }
            val record = fixture.tutorials.create("ctx_scroll_move", "长文", text, TutorialResourceState())
            lateinit var panel: UnderstandingPanel
            lateinit var editor: TutorialFileEditor
            var sourcePosition = 0
            fixture.onEdt { uiRead {
                panel = UnderstandingPanel(fixture.graphs)
                fixture.tutorials.navigation.openInPanel(record.id)
                layout(panel.explanation!!.view)
                prepareTutorialEditor(fixture.tutorials, record.id)
                fixture.tutorials.store.saveReading(record.id, TutorialReadingState(previewSource = text.indexOf("第3段")))
            } }
            javax.swing.SwingUtilities.invokeAndWait {}
            try {
                fixture.onEdt { uiRead {
                    val original = panel.explanation!!.view
                    original.preview.followSource(text.indexOf("第40段"))
                    sourcePosition = original.preview.topSource()
                    assertTrue(sourcePosition > text.indexOf("第30段"))
                    assertEquals(sourcePosition, original.captureReading().previewSource, "迁移快照必须捕获当前阅读位置")
                    fixture.tutorials.open(record.id)
                    val manager = FileEditorManager.getInstance(fixture.project)
                    editor = manager.getAllEditors(manager.openFiles.filterIsInstance<TutorialVirtualFile>().single()).filterIsInstance<TutorialFileEditor>().single()
                    layout(editor.view)
                } }
                javax.swing.SwingUtilities.invokeAndWait {}
                fixture.onEdt { uiRead {
                    assertTrue(kotlin.math.abs(editor.view.preview.topSource() - sourcePosition) < 30, "迁移前=$sourcePosition，编辑器=${editor.view.preview.topSource()}，快照=${editor.view.captureReading()}，尺寸=${editor.view.preview.size}，期望=${editor.view.preview.preferredSize}，视口=${editor.view.previewScroll.viewport.viewPosition}")
                    fixture.tutorials.navigation.moveToPanel(record.id)
                    layout(panel.explanation!!.view)
                } }
                javax.swing.SwingUtilities.invokeAndWait {}
                fixture.onEdt {
                    assertTrue(kotlin.math.abs(panel.explanation!!.view.preview.topSource() - sourcePosition) < 30, "迁移前=$sourcePosition，插件=${panel.explanation!!.view.preview.topSource()}")
                }
            } finally { fixture.onEdt { Disposer.dispose(panel) } }
        }
    }

    private fun layout(view: TutorialEditorView) {
        view.setSize(900, 500)
        fun layoutTree(component: java.awt.Component) {
            if (component is java.awt.Container) { component.doLayout(); component.components.forEach(::layoutTree) }
        }
        repeat(3) { layoutTree(view) }
        view.preview.setSize(view.previewScroll.viewport.extentSize.width, view.preview.preferredSize.height)
    }

    @Test fun `return target survives migration and stale graph origin falls back to the catalog`() {
        TutorialMcpFixture("TutorialReturnOrigin").use { fixture ->
            fixture.tutorials.store.saveContext(TutorialContext("ctx_return", "返回", emptyList()))
            val tutorial = fixture.tutorials.create("ctx_return", "教材", "正文", TutorialResourceState())
            val source = fixture.source()["sourceId"]!!.let { (it as kotlinx.serialization.json.JsonPrimitive).content }
            val graph = fixture.graphs.core.present(4, "origin", "原图", UnderstandingGraph(listOf(GraphNode("n", "节点", anchor = fixture.tutorials.sources.anchor(source), tutorialId = tutorial.id)), emptyList()), "root")
            fixture.graphs.storage.loadRecord(graph.id)
            lateinit var panel: UnderstandingPanel
            fixture.onEdt { uiRead { fixture.graphs.showRoot(graph); panel = UnderstandingPanel(fixture.graphs) } }
            try {
                fixture.onEdt { uiRead {
                    val origin = TutorialOrigin(fixture.graphs.panelLocation())
                    fixture.tutorials.navigation.openInPanel(tutorial.id, origin)
                    prepareTutorialEditor(fixture.tutorials, tutorial.id)
                    fixture.tutorials.open(tutorial.id)
                    val manager = FileEditorManager.getInstance(fixture.project)
                    val file = manager.openFiles.filterIsInstance<TutorialVirtualFile>().single()
                    val editor = manager.getAllEditors(file).single()
                    fixture.tutorials.navigation.openInPanel(tutorial.id)
                    assertNull(panel.explanation, "从目录激活已有 Tab 不迁移宿主")
                    assertSame(editor, manager.getAllEditors(file).single())
                    assertEquals(origin, fixture.tutorials.navigation.origin(tutorial.id))
                    fixture.tutorials.navigation.moveToPanel(tutorial.id)
                    assertEquals(origin, panel.explanation?.origin)
                    assertEquals("返回理解图", panel.explanation?.view?.backButton?.accessibleContext?.accessibleName)
                    panel.explanation!!.view.backButton!!.click()
                    assertNull(panel.explanation)
                    assertEquals(PanelPage.CANVAS, fixture.graphs.panelPage)
                    assertEquals(graph.id, fixture.graphs.panelRecordId)
                    fixture.tutorials.navigation.openInPanel(tutorial.id, TutorialOrigin(origin.graph!!.copy(recordId = "missing")))
                    panel.explanation!!.view.backButton!!.click()
                    assertEquals(PanelPage.TUTORIALS, fixture.graphs.panelPage)
                } }
            } finally { fixture.onEdt { Disposer.dispose(panel) } }
        }
    }

    @Test fun `failed target construction keeps the original editor open`() {
        TutorialMcpFixture("TutorialMigrationFailure").use { fixture ->
            fixture.tutorials.store.saveContext(TutorialContext("ctx_fail", "失败", emptyList()))
            val record = fixture.tutorials.create("ctx_fail", "教材", "正文", TutorialResourceState())
            fixture.onEdt { uiRead {
                prepareTutorialEditor(fixture.tutorials, record.id)
                fixture.tutorials.open(record.id)
                val manager = FileEditorManager.getInstance(fixture.project)
                val file = manager.openFiles.filterIsInstance<TutorialVirtualFile>().single()
                val editor = manager.getAllEditors(file).single()
                val binding = fixture.tutorials.navigation.attach(object : TutorialPanelHost {
                    override fun showTutorial(id: String, origin: TutorialOrigin, reading: TutorialReadingState?): TutorialEditorView = error("目标打开失败")
                    override fun currentTutorial(id: String): TutorialEditorView? = null
                    override fun releaseTutorial(id: String) = Unit
                })
                try {
                    assertFailsWith<IllegalStateException> { fixture.tutorials.navigation.moveToPanel(record.id) }
                    assertTrue(manager.isFileOpen(file))
                    assertSame(editor, manager.getAllEditors(file).single())
                    assertTrue(editor.isValid)
                } finally { binding.close() }
            } }
        }
    }

    @Test fun `failed editor creation keeps the original panel and document alive`() {
        TutorialMcpFixture("TutorialEditorMigrationFailure").use { fixture ->
            fixture.tutorials.store.saveContext(TutorialContext("ctx_editor_fail", "迁移失败", emptyList()))
            val record = fixture.tutorials.create("ctx_editor_fail", "教材", "正文", TutorialResourceState())
            fixture.onEdt { uiRead {
                val panel = UnderstandingPanel(fixture.graphs)
                try {
                    fixture.tutorials.navigation.openInPanel(record.id)
                    val original = assertNotNull(panel.explanation).view
                    fixture.tutorials.editorFile(record.id).putUserData(com.intellij.openapi.fileEditor.FileEditorProvider.KEY,
                        object : com.intellij.openapi.fileEditor.FileEditorProvider by TutorialEditorProvider() {
                            override fun createEditor(project: com.intellij.openapi.project.Project, file: com.intellij.openapi.vfs.VirtualFile): com.intellij.openapi.fileEditor.FileEditor = error("编辑器创建失败")
                        })
                    assertFailsWith<IllegalStateException> { fixture.tutorials.open(record.id) }
                    assertSame(original, panel.explanation?.view)
                    assertFalse(original.editor.isDisposed)
                    assertEquals(PanelPage.TUTORIAL, fixture.graphs.panelPage)
                    assertSame(fixture.tutorials.document(record.id), original.editor.document)
                } finally { Disposer.dispose(panel) }
            } }
        }
    }

    @Test fun `back remains available in the three detail layouts`() {
        TutorialMcpFixture("TutorialBackToolbar").use { fixture ->
            fixture.tutorials.store.saveContext(TutorialContext("ctx_back", "返回", emptyList()))
            val record = fixture.tutorials.create("ctx_back", "教材", "<!-- lessplain:step one -->\n正文", TutorialResourceState())
            fixture.onEdt { uiRead {
                val view = TutorialEditorView(fixture.project, record.id, panel = true, back = TutorialBack("返回目录") {})
                try {
                    for (mode in TutorialDisplayMode.entries.filterNot { it == TutorialDisplayMode.STEPS }) {
                        view.display(mode)
                        val back = assertNotNull(view.backButton)
                        assertTrue(javax.swing.SwingUtilities.isDescendingFrom(back, view))
                    }
                } finally { view.close() }
            } }
        }
    }

    @Test fun `directory opens an answer from edit mode and opens the body again from the file entry`() {
        TutorialMcpFixture("TutorialDetailAnswer").use { fixture ->
            fixture.tutorials.store.saveContext(TutorialContext("ctx_detail", "正文细读", emptyList()))
            val markdown = "<!-- lessplain:step one -->\n第一点。"
            val record = fixture.tutorials.create("ctx_detail", "教材", markdown, TutorialResourceState())
            val step = tutorialSteps(markdown).single()
            val question = fixture.tutorials.annotationDraft(record.id, step.start, step.end, "question").copy(
                stepId = step.id, status = "answered", answer = "这是回答。",
            )
            fixture.tutorials.store.createAnnotation(question)
            val answer = tutorialReadingSteps(markdown, listOf(question)).last()

            fixture.onEdt { uiRead {
                val panel = UnderstandingPanel(fixture.graphs)
                try {
                    val navigation = fixture.tutorials.navigation
                    navigation.openInPanel(record.id)
                    val view = assertNotNull(panel.explanation).view
                    view.display(TutorialDisplayMode.EDIT)
                    navigation.openDetail(record.id, answer)
                    layout(view)
                    assertEquals(TutorialDisplayMode.PREVIEW, view.mode)
                    assertEquals(step.start, view.editor.caretModel.offset)
                    assertContains(view.preview.text, "这是回答。")
                    navigation.openDetail(record.id, null)
                    assertContains(view.preview.text, "第一点。")
                } finally { Disposer.dispose(panel) }
            } }
        }
    }
}
