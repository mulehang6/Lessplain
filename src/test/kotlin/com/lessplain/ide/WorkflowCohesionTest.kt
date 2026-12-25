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
import com.lessplain.ide.results.UnifiedPendingHandoff
import com.lessplain.ide.results.formatUnifiedPending
import com.lessplain.ide.results.loadResultLocation
import com.lessplain.ide.source.SourceMaterialIndex
import com.lessplain.ide.source.nextMaterialHit
import com.lessplain.mcp.GraphMcpFixture
import com.lessplain.model.GraphNode
import com.lessplain.model.SourceAnchor
import com.lessplain.model.UnderstandingGraph
import com.lessplain.storage.search.historyRows
import com.lessplain.storage.sha256
import com.lessplain.ui.AskSelectedCodeAction
import com.lessplain.ui.ShowEditorMaterialsAction
import java.util.concurrent.TimeUnit
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Test

class WorkflowCohesionTest {
    @Test fun `source widget and context menu read the latest sorted offset snapshots`() {
        GraphMcpFixture("LessplainSourceMaterialIndex").use { fixture ->
            val code = "fun run(): Flow<Event> = TODO()"
            fixture.source(code)
            graph(fixture, code)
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
                await(fixture) { index.hits(editor).size == 1 }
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

    @Test fun `queued graph answers reach the inbox`() {
        GraphMcpFixture("LessplainUnifiedPending").use { fixture ->
            val code = "fun run(): Flow<Event> = TODO()"
            val source = fixture.source(code).getValue("sourceId")
            val graph = graph(fixture, code)
            val graphQuestion = fixture.graphs.core.prepareQuestion("图里的问题", fixture.graphs.core.captureContext(graph.id, "node").token).question
            lateinit var handoff: UnifiedPendingHandoff
            fixture.onEdt { uiRead {
                handoff = fixture.project.getService(UnifiedPendingHandoff::class.java)
            } }
            await(fixture) { handoff.items.size == 1 }
            fixture.onEdt {
                val text = formatUnifiedPending(handoff.items)
                listOf(graph.id, graphQuestion.id, graphQuestion.contextToken,
                    "lessplain_graph_read", "lessplain_context").forEach { assertContains(text, it) }
            }
            fixture.call("lessplain_graph_update", buildJsonObject {
                put("id", graph.id)
                put("expectedRevision", graph.revision)
                put("questionId", graphQuestion.id)
                put("graph", buildJsonObject {
                    put("nodes", buildJsonArray {
                        add(buildJsonObject { put("id", "node"); put("label", "说明已补入原图"); put("sourceId", source) })
                    })
                    put("edges", JsonArray(emptyList()))
                })
            })
            val results = fixture.graphs.resultInbox.pending()
            val graphResult = results.single { it.questionId == graphQuestion.id }
            val location = assertNotNull(loadResultLocation(fixture.graphs.repository, graphResult))
            assertEquals("node", location.nodeId)
            assertEquals("说明已补入原图", location.record.graph.nodes.single().label)
            assertEquals(graph.revision + 1, location.record.revision)
            await(fixture) { handoff.items.isEmpty() }
        }
    }

    @Test fun `history rolls up questions from descendants before paging`() {
        GraphMcpFixture("LessplainHistorySummary").use { fixture ->
            val code = "fun run(): Flow<Event> = TODO()"
            fixture.source(code)
            val root = com.lessplain.core.UnderstandingCore(fixture.graphs.repository).present(
                4, "root", "无锚点根图", UnderstandingGraph(listOf(GraphNode("node", "步骤")), emptyList()), "root",
            )
            val context = fixture.graphs.core.captureContext(root.id, "node")
            val child = fixture.graphs.core.present(4, "child", "子图标题",
                UnderstandingGraph(listOf(GraphNode("node", "步骤", anchor = SourceAnchor("Flow.txt", null, code, sha256(code)))), emptyList()),
                "child", context.token)
            fixture.graphs.core.prepareQuestion("子图待答", fixture.graphs.core.captureContext(child.id, "node").token)
            val row = fixture.graphs.repository.historyRows("子图标题", 1, 0, "Flow.txt").single()
            assertEquals(root.id, row.record.id)
            assertEquals(1, row.summary.pending)
            assertTrue(fixture.graphs.repository.historyRows("", 1, 0, "Other.kt").isEmpty())
        }
    }

    private fun graph(fixture: GraphMcpFixture, code: String) = fixture.graphs.core.present(
        4, "graph", "理解图", UnderstandingGraph(listOf(GraphNode("node", "步骤",
            anchor = SourceAnchor("Flow.txt", null, code, sha256(code)))), emptyList()), "root",
    )

    private fun await(fixture: GraphMcpFixture, condition: () -> Boolean) {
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
