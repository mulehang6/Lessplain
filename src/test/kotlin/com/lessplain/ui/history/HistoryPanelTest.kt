package com.lessplain.ui.history

import com.lessplain.ide.canvas.PanelPage
import com.lessplain.ide.results.PendingResult
import com.lessplain.ide.uiRead
import com.lessplain.model.GraphNode
import com.lessplain.model.UnderstandingGraph
import com.lessplain.tutorial.TutorialMcpFixture
import com.lessplain.ui.UnderstandingHistoryAction
import com.lessplain.ui.canvas.UnderstandingPanelRequest
import com.lessplain.ui.canvas.readUnderstandingPanelData
import java.awt.event.ActionEvent
import java.awt.event.InputMethodEvent
import java.text.AttributedString
import javax.swing.JScrollPane
import kotlin.test.*
import org.junit.jupiter.api.Test

class HistoryPanelTest {
    @Test fun `loading error and results preserve search editor document and caret through Chinese composition`() {
        TutorialMcpFixture("LessplainHistoryInput").use { fixture ->
            fixture.onEdt { uiRead {
                val queries = mutableListOf<String>()
                val panel = HistoryPanel(fixture.graphs, queryChanged = queries::add)
                try {
                    val field = panel.search.textEditor
                    val document = field.document
                    panel.search.text = "zhong"
                    field.caretPosition = 5
                    fun composition(value: String, committed: Int) {
                        val event = InputMethodEvent(field, InputMethodEvent.INPUT_METHOD_TEXT_CHANGED,
                            AttributedString(value).iterator, committed, null, null)
                        field.inputMethodListeners.forEach { it.inputMethodTextChanged(event) }
                    }
                    composition("zhong", 0)
                    panel.submitQuery()
                    assertTrue(queries.isEmpty(), "拼音尚未提交时不能发起搜索")
                    panel.update(null, 0, {}, {})
                    panel.update(Result.failure(IllegalStateException("读取失败")), 0, {}, {})
                    assertSame(field, panel.search.textEditor); assertSame(document, field.document)
                    assertEquals("zhong", field.text); assertEquals(5, field.caretPosition)
                    panel.search.text = "中文"
                    composition("中文", 2)
                    panel.submitQuery()
                    assertEquals(listOf("中文"), queries)
                    field.caretPosition = 1
                    panel.update(Result.success(HistoryPage(emptyList())), 0, {}, {})
                    assertEquals(1, field.caretPosition); assertSame(document, field.document)
                    field.document.insertString(1, "a", null)
                    panel.submitQuery()
                    assertEquals(listOf("中文", "中a文"), queries)
                    val scroll = panel.records.components.single() as JScrollPane
                    assertEquals(0, scroll.border.getBorderInsets(scroll).let { it.top + it.left + it.right + it.bottom })
                } finally { panel.close() }
            } }
        }
    }

    @Test fun `history row opens its unread answer and clearing unread updates the existing row`() {
        TutorialMcpFixture("LessplainHistoryUnread").use { fixture ->
            val code = "fun run(): Flow<Event> = TODO()"
            fixture.source(code)
            val anchor = com.lessplain.model.SourceAnchor("Flow.txt", null, code, com.lessplain.storage.sha256(code), 1)
            val graph = UnderstandingGraph(listOf(GraphNode("n", "节点", anchor = anchor)), emptyList())
            val root = fixture.graphs.core.present(4, "root", "根问题", graph, "root")
            val question = fixture.graphs.core.prepareQuestion("追问", fixture.graphs.core.captureContext(root.id, "n").token).question
            val child = fixture.graphs.core.present(4, "child", question.text, graph, "child", questionId = question.id)
            val pending = PendingResult("question:${question.id}", child.id, question.id, 10)
            val request = UnderstandingPanelRequest(PanelPage.HISTORY, null, null, emptyList(), "")
            val data = readUnderstandingPanelData(fixture.graphs.repository, request, listOf(pending))
            assertEquals(pending, data.history.unread[root.id])
            lateinit var panel: HistoryPanel
            fixture.onEdt { uiRead {
                fixture.graphs.storage.remember(root)
                fixture.graphs.resultInbox.pending().forEach { fixture.graphs.resultInbox.markViewed(it.key) }
                fixture.graphs.resultInbox.register(pending)
                panel = HistoryPanel(fixture.graphs) {}
                panel.update(Result.success(data.history), 0, {}, {})
                assertEquals(pending, panel.records.list.selectedValue.pending)
                panel.records.list.actionMap.get("open").actionPerformed(ActionEvent(panel.records.list, 0, "open"))
            } }
            try {
                val deadline = System.nanoTime() + 5_000_000_000L
                var viewed = false
                while (!viewed && System.nanoTime() < deadline) {
                    fixture.onEdt { viewed = fixture.graphs.panelFocusQuestionId == question.id && fixture.graphs.resultInbox.pending().isEmpty() }
                    if (!viewed) Thread.sleep(10)
                }
                assertTrue(viewed, "从历史条目打开时应定位具体追问并清除它的未读")
                val refreshed = readUnderstandingPanelData(fixture.graphs.repository, request, fixture.graphs.resultInbox.pending())
                fixture.onEdt { panel.update(Result.success(refreshed.history), 0, {}, {}); assertNull(panel.records.list.selectedValue.pending) }
            } finally { fixture.onEdt { panel.close() } }
        }
    }

    @Test fun `title action enters graph history without a popup`() {
        TutorialMcpFixture("GraphTitleHistory").use { fixture ->
            fixture.onEdt {
                fixture.graphs.showTutorialPage()
                val action = UnderstandingHistoryAction(fixture.graphs)
                action.actionPerformed(com.intellij.openapi.actionSystem.AnActionEvent.createEvent(
                    action, com.intellij.openapi.actionSystem.DataContext.EMPTY_CONTEXT, null, "LessplainTest",
                    com.intellij.openapi.actionSystem.ActionUiKind.NONE, null,
                ))
                assertEquals(com.lessplain.ide.canvas.PanelPage.HISTORY, fixture.graphs.panelPage)
            }
        }
    }
    @Test fun `saved results stay unread while reading a tutorial and open only on request`() {
        TutorialMcpFixture("GraphResultDoesNotChangePage").use { fixture ->
            fixture.onEdt { fixture.graphs.showTutorialPage() }
            val core = com.lessplain.core.UnderstandingCore(fixture.graphs.repository)
            val graph = core.present(4, "notify-only", "通知测试",
                com.lessplain.model.UnderstandingGraph(listOf(com.lessplain.model.GraphNode("n", "节点")), emptyList()), "root")
            fixture.graphs.resultSaved(recordId = graph.id)
            val deadline = System.nanoTime() + 5_000_000_000L
            while (fixture.graphs.resultInbox.pending().none { it.notified } && System.nanoTime() < deadline) Thread.sleep(10)
            val pending = fixture.graphs.resultInbox.pending().single()
            assertTrue(pending.notified)
            fixture.onEdt {
                assertEquals(com.lessplain.ide.canvas.PanelPage.TUTORIALS, fixture.graphs.panelPage)
                fixture.graphs.showResult(pending)
            }
            while (fixture.graphs.resultInbox.pending().isNotEmpty() && System.nanoTime() < deadline) Thread.sleep(10)
            fixture.onEdt {
                assertEquals(com.lessplain.ide.canvas.PanelPage.CANVAS, fixture.graphs.panelPage)
                assertEquals(graph.id, fixture.graphs.panelRecordId)
                assertTrue(fixture.graphs.resultInbox.pending().isEmpty())
            }
        }
    }

}
