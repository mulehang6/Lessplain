package com.lessplain.ide

import com.intellij.openapi.actionSystem.ActionUiKind
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.editor.EditorKind
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.ide.CopyPasteManager
import com.lessplain.ide.results.UnifiedPendingHandoff
import com.lessplain.ide.results.formatUnifiedPending
import com.lessplain.ide.results.loadResultLocation
import com.lessplain.ide.source.SourceMaterialIndex
import com.lessplain.ide.source.nextMaterialHit
import com.lessplain.model.GraphNode
import com.lessplain.model.SourceAnchor
import com.lessplain.model.UnderstandingGraph
import com.lessplain.storage.GraphReferenceTarget
import com.lessplain.storage.MaterialReference
import com.lessplain.storage.TutorialReferenceKind
import com.lessplain.storage.TutorialReferenceTarget
import com.lessplain.storage.addMaterialReference
import com.lessplain.storage.historyRows
import com.lessplain.storage.sha256
import com.lessplain.tutorial.TutorialMcpFixture
import com.lessplain.tutorial.reading.TutorialReadingSession
import com.lessplain.ui.AskSelectedCodeAction
import com.lessplain.ui.ShowEditorMaterialsAction
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.util.concurrent.TimeUnit
import javax.swing.JPanel
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Test

class WorkflowCohesionTest {
    @Test fun `source widget and context menu read the latest sorted offset snapshots`() {
        TutorialMcpFixture("LessplainSourceMaterialIndex").use { fixture ->
            val code = "fun run(): Flow<Event> = TODO()"
            val sourceId = fixture.source(code).getValue("sourceId").jsonPrimitive.content
            graph(fixture, code)
            createTutorial(fixture, sourceId)
            lateinit var editor: Editor
            lateinit var index: SourceMaterialIndex
            lateinit var count: AnAction
            val menu = ShowEditorMaterialsAction()
            fun visible(action: AnAction, target: Editor): Boolean {
                val context = SimpleDataContext.builder()
                    .add(CommonDataKeys.PROJECT, fixture.project)
                    .add(CommonDataKeys.EDITOR, target).build()
                return AnActionEvent.createEvent(action, context, null, "LessplainTest", ActionUiKind.NONE, null)
                    .also(action::update).presentation.isEnabledAndVisible
            }
            fixture.onEdt {
                val original = assertNotNull(FileEditorManager.getInstance(fixture.project).selectedTextEditor)
                editor = EditorFactory.getInstance().createEditor(original.document, fixture.project, EditorKind.MAIN_EDITOR)
                count = assertNotNull(SourceMaterialWidgetProvider().createAction(editor)).getChildren(null).first()
                index = fixture.project.getService(SourceMaterialIndex::class.java)
                val unbound = EditorFactory.getInstance().createEditor(EditorFactory.getInstance().createDocument("无关联"), fixture.project)
                try { assertFalse(visible(menu, unbound)) } finally { EditorFactory.getInstance().releaseEditor(unbound) }
                assertFalse(visible(AskSelectedCodeAction(), editor))
            }
            try {
                await(fixture) { index.hits(editor).size == 2 }
                var initial = 0
                fixture.onEdt {
                    val hits = index.hits(editor)
                    assertTrue(visible(menu, editor))
                    assertTrue(visible(count, editor))
                    assertEquals(hits.sortedBy { it.range.startOffset }, hits)
                    initial = hits.first().range.startOffset
                    assertEquals(hits.last(), nextMaterialHit(hits, initial, false))
                    assertEquals(hits.first(), nextMaterialHit(hits, hits.last().range.startOffset, true))
                    WriteCommandAction.runWriteCommandAction(fixture.project, Runnable { editor.document.insertString(0, "\n") })
                    assertTrue(index.hits(editor).isEmpty())
                }
                await(fixture) { index.hits(editor).firstOrNull()?.range?.startOffset == initial + 1 }
            } finally { fixture.onEdt { EditorFactory.getInstance().releaseEditor(editor) } }
        }
    }

    @Test fun `queued questions preserve clipboard and both tool answers reach the inbox`() {
        TutorialMcpFixture("LessplainUnifiedPending").use { fixture ->
            val code = "fun run(): Flow<Event> = TODO()"
            val sourceId = fixture.source(code).getValue("sourceId").jsonPrimitive.content
            val graph = graph(fixture, code)
            val graphQuestion = fixture.graphs.core.prepareQuestion("图里的问题", fixture.graphs.core.captureContext(graph.id, "node").token).question
            val tutorial = createTutorial(fixture, sourceId)
            assertEquals(tutorial, fixture.graphs.resultInbox.pending().single { !it.isUpdate }.tutorialId)
            lateinit var handoff: UnifiedPendingHandoff
            lateinit var questionId: String
            fixture.onEdt { uiRead {
                val clipboard = CopyPasteManager.getInstance()
                val previous = clipboard.contents
                clipboard.setContents(StringSelection("原剪贴板内容"))
                try {
                    val before = EditorFactory.getInstance().allEditors.size
                    val session = TutorialReadingSession(fixture.tutorials, tutorial, null, {}, JPanel())
                    try {
                        session.steps.select("one")
                        assertEquals(before, EditorFactory.getInstance().allEditors.size)
                        val draft = session.steps.question(null, null).copy(text = "教程里的追问")
                        fixture.tutorials.store.createAnnotation(draft)
                        questionId = fixture.tutorials.submitQuestion(draft.id, copyToClipboard = false).id
                        assertEquals("原剪贴板内容", clipboard.getContents(DataFlavor.stringFlavor))
                    } finally { session.close() }
                } finally { previous?.let(clipboard::setContents) }
                handoff = fixture.project.getService(UnifiedPendingHandoff::class.java)
            } }
            await(fixture) { handoff.items.size == 2 }
            fixture.onEdt {
                val text = formatUnifiedPending(handoff.items)
                listOf(graph.id, graphQuestion.id, graphQuestion.contextToken, tutorial, questionId,
                    "lessplain_graph_read", "lessplain_tutorial_read", "lessplain_context").forEach { assertContains(text, it) }
            }
            fixture.call("lessplain_graph_update", answer(graphQuestion.id))
            fixture.call("lessplain_tutorial_update", answer(questionId))
            fixture.call("lessplain_tutorial_update", buildJsonObject {
                put("id", tutorial)
                put("expectedRevision", 1)
                put("edits", kotlinx.serialization.json.buildJsonArray {
                    add(buildJsonObject { put("find", "第一处"); put("replace", "已更新第一处") })
                })
            })
            fixture.call("lessplain_tutorial_update", kotlinx.serialization.json.Json.parseToJsonElement(
                """{"id":"$tutorial","expectedRevision":0,"simulation":{"id":"play","language":"kotlin","code":"println(1)","scenarios":[{"id":"on","label":"执行","steps":[{"highlightLines":[1],"caption":"打印"}]}]}}""",
            ).jsonObject)
            val results = fixture.graphs.resultInbox.pending()
            assertEquals(3, results.size, "没有被教程引用的资源不会标为未读")
            val graphResult = results.single { it.questionId == graphQuestion.id }
            val location = assertNotNull(loadResultLocation(fixture.graphs.repository, graphResult, openAnswer = true))
            assertEquals("node", location.nodeId)
            assertEquals("完整答复", location.answer?.answer)
            assertEquals("one", results.single { it.annotationId == questionId }.stepId)
            assertFalse(results.any { it.tutorialId == tutorial && !it.isUpdate })
            val edit = results.single { it.tutorialId == tutorial && it.isUpdate && it.annotationId == null }
            assertEquals(setOf("one"), edit.unreadTutorialRows())
            await(fixture) { handoff.items.isEmpty() }
        }
    }

    @Test fun `history rolls up questions and distinct tutorials from descendants before paging`() {
        TutorialMcpFixture("LessplainHistorySummary").use { fixture ->
            val code = "fun run(): Flow<Event> = TODO()"
            val source = fixture.source(code).getValue("sourceId").jsonPrimitive.content
            val tutorial = createTutorial(fixture, source)
            val root = com.lessplain.core.UnderstandingCore(fixture.graphs.repository).present(
                4, "root", "无锚点根图", UnderstandingGraph(listOf(GraphNode("node", "步骤")), emptyList()), "root",
            )
            val context = fixture.graphs.core.captureContext(root.id, "node")
            val child = fixture.graphs.core.present(4, "child", "子图标题",
                UnderstandingGraph(listOf(GraphNode("node", "步骤", anchor = SourceAnchor("Flow.txt", null, code, sha256(code)))), emptyList()),
                "child", context.token)
            fixture.graphs.core.prepareQuestion("子图待答", fixture.graphs.core.captureContext(child.id, "node").token)
            fixture.graphs.repository.addMaterialReference(MaterialReference(GraphReferenceTarget(root.id), TutorialReferenceTarget(TutorialReferenceKind.FILE, tutorial)))
            fixture.graphs.repository.addMaterialReference(MaterialReference(GraphReferenceTarget(child.id, "node"), TutorialReferenceTarget(TutorialReferenceKind.STEP, tutorial, "one")))
            val row = fixture.graphs.repository.historyRows("子图标题", 1, 0, "Flow.txt").single()
            assertEquals(root.id, row.record.id)
            assertEquals(1, row.summary.pending)
            assertEquals(1, row.summary.tutorials)
            assertTrue(fixture.graphs.repository.historyRows("", 1, 0, "Other.kt").isEmpty())
        }
    }

    private fun graph(fixture: TutorialMcpFixture, code: String) = fixture.graphs.core.present(
        4, "graph", "理解图", UnderstandingGraph(listOf(GraphNode("node", "步骤",
            anchor = SourceAnchor("Flow.txt", null, code, sha256(code)))), emptyList()), "root",
    )

    private fun createTutorial(fixture: TutorialMcpFixture, sourceId: String): String {
        val context = fixture.call("lessplain_context", buildJsonObject { put("question", "开始阅读") }).getValue("contextId").jsonPrimitive.content
        return fixture.call("lessplain_tutorial_create", buildJsonObject {
            put("contextId", context)
            put("title", "教程")
            put("markdown", "<!-- lessplain:step one source=$sourceId -->\n\n第一处\n")
        }).getValue("tutorial").jsonObject.getValue("id").jsonPrimitive.content
    }

    private fun answer(id: String) = buildJsonObject {
        put("answer", buildJsonObject { put("questionId", id); put("markdown", "完整答复") })
    }

    private fun await(fixture: TutorialMcpFixture, condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (System.nanoTime() < deadline) {
            var completed = false
            fixture.onEdt { completed = condition() }
            if (completed) return
            Thread.sleep(10)
        }
        error("等待读取快照超时")
    }
}
