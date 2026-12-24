package com.lessplain.ui

import com.intellij.openapi.util.Disposer
import com.lessplain.ide.uiRead
import com.lessplain.model.GraphNode
import com.lessplain.model.UnderstandingGraph
import com.lessplain.mcp.GraphMcpFixture
import com.lessplain.ui.canvas.PanelCanvasView
import java.util.concurrent.TimeUnit
import kotlin.test.*
import org.junit.jupiter.api.Test

class UnderstandingPanelTest {
    @Test fun `native panel keeps the search document through actual asynchronous refreshes`() {
        GraphMcpFixture("LessplainNativePanelSearch").use { fixture ->
            fixture.graphs.core.present(4, "history", "中文问题", sourceGraph(fixture), "root")
            lateinit var panel: UnderstandingPanel
            fixture.onEdt { panel = UnderstandingPanel(fixture.graphs) }
            try {
                await(fixture) { panel.history.records.list.model.size == 1 }
                fixture.onEdt {
                    val field = panel.history.search.textEditor
                    val document = field.document
                    field.text = "中文"
                    field.caretPosition = 1
                    panel.history.submitQuery()
                    fixture.graphs.notifyChanged()
                    assertSame(document, field.document)
                }
                await(fixture) { panel.history.records.list.model.size == 1 }
                fixture.onEdt {
                    assertEquals("中文", panel.history.search.textEditor.text)
                    assertEquals(1, panel.history.search.textEditor.caretPosition)
                }
            } finally { fixture.onEdt { Disposer.dispose(panel) } }
        }
    }

    @Test fun `selection and service refresh preserve canvas identity and routing remains panel local`() {
        GraphMcpFixture("LessplainNativePanelCanvas").use { fixture ->
            val graph = sourceGraph(fixture)
            val root = fixture.graphs.core.present(4, "root", "工具窗口", graph, "root")
            val other = fixture.graphs.core.present(4, "other", "其他标签", graph, "root")
            lateinit var panel: UnderstandingPanel
            fixture.onEdt { uiRead { fixture.graphs.showRoot(root); panel = UnderstandingPanel(fixture.graphs) } }
            try {
                await(fixture) { panel.canvas != null }
                lateinit var original: PanelCanvasView
                var diagramDisposed = false
                fixture.onEdt { uiRead {
                    original = assertNotNull(panel.canvas)
                    Disposer.register(original.diagram) { diagramDisposed = true }
                    fixture.graphs.select(other, "n", navigateSource = false)
                    fixture.graphs.notifyChanged()
                } }
                await(fixture) { panel.canvas === original }
                fixture.onEdt {
                    assertEquals(root.id, fixture.graphs.panelRecordId)
                    assertSame(original, panel.canvas)
                    fixture.graphs.showHistory()
                }
                await(fixture) { panel.canvas == null }
                fixture.onEdt { assertTrue(diagramDisposed); uiRead { fixture.graphs.showRoot(root) } }
                await(fixture) { panel.canvas != null }
                fixture.onEdt { assertNotSame(original, panel.canvas) }
            } finally { fixture.onEdt { Disposer.dispose(panel) } }
        }
    }

    @Test fun `disposing a panel rejects pending reads and releases its canvas`() {
        GraphMcpFixture("LessplainNativePanelClose").use { fixture ->
            val root = fixture.graphs.core.present(4, "root", "关闭", sourceGraph(fixture), "root")
            lateinit var panel: UnderstandingPanel
            fixture.onEdt { uiRead {
                fixture.graphs.showRoot(root)
                panel = UnderstandingPanel(fixture.graphs)
                Disposer.dispose(panel)
                fixture.graphs.notifyChanged()
            } }
            // 等到打开根图的异步选择完成，关闭的面板不能被迟到结果重新填充。
            fixture.awaitFirstBrowse(root.id)
            fixture.onEdt { assertEquals(0, panel.componentCount); assertNull(panel.canvas) }
        }
    }

    @Test fun `ordinary edge expansion and back restore the previous diagram and viewport`() {
        GraphMcpFixture("LessplainExpansionNavigation").use { fixture ->
            val service = fixture.graphs
            val graph = UnderstandingGraph(
                listOf(GraphNode("a", "发布", "concept"), GraphNode("b", "同步", "concept")),
                listOf(com.lessplain.model.GraphEdge("send", "a", "b", "data_flow")),
            )
            val root = service.core.present(4, "root", "概览", graph, "root")
            val origin = com.lessplain.model.ExpansionRef(root.id, 1, "edge", "send")
            val child = service.core.present(4, "child", "消息", graph, "expand", expandFrom = origin)
            lateinit var panel: UnderstandingPanel
            fixture.onEdt { uiRead { service.showRoot(root); panel = UnderstandingPanel(service) } }
            try {
                await(fixture) { panel.canvas?.diagram?.expansions?.edge("send")?.label == "进入连线子图" }
                fixture.onEdt { uiRead {
                    val diagram = panel.canvas!!.diagram
                    diagram.setSize(640, 480)
                    diagram.requestLayout()
                } }
                await(fixture) { panel.canvas?.diagram?.layoutReady == true }
                fixture.onEdt { uiRead {
                    val diagram = panel.canvas!!.diagram
                    diagram.zoom = 1.15
                    diagram.centerX = 234.0
                    diagram.centerY = 345.0
                    diagram.expansions.edge("send")!!.perform()
                } }
                await(fixture) { panel.canvas?.diagram?.record?.id == child.id }
                fixture.onEdt { uiRead {
                    assertEquals(origin, service.panelSession.load()?.layers?.single()?.origin)
                    assertTrue(panel.canvas!!.back.isEnabled)
                    panel.canvas!!.back.doClick(0)
                } }
                await(fixture) { panel.canvas?.diagram?.record?.id == root.id }
                fixture.onEdt { uiRead {
                    val diagram = panel.canvas!!.diagram
                    diagram.setSize(640, 480)
                    diagram.requestLayout()
                } }
                await(fixture) { panel.canvas?.diagram?.layoutReady == true }
                fixture.onEdt {
                    assertTrue(service.panelLayers.isEmpty())
                    assertEquals(1.15, panel.canvas!!.diagram.zoom)
                    assertEquals(234.0, panel.canvas!!.diagram.centerX)
                    assertEquals(345.0, panel.canvas!!.diagram.centerY)
                    assertEquals("进入连线子图", panel.canvas!!.diagram.expansions.edge("send")?.label)
                    val state = service.graphStates.get(com.lessplain.ide.canvas.GraphLayerKey(root.id))
                    assertEquals(1.15, state.browse?.zoom)
                    assertEquals(234.0, state.browse?.panX)
                    assertEquals(345.0, state.browse?.panY)
                }
            } finally { fixture.onEdt { Disposer.dispose(panel) } }
        }
    }

    private fun sourceGraph(fixture: GraphMcpFixture): UnderstandingGraph {
        val code = "fun run(): Flow<Event> = TODO()"
        fixture.source(code)
        val anchor = com.lessplain.model.SourceAnchor("Flow.txt", null, code, com.lessplain.storage.sha256(code), 1)
        return UnderstandingGraph(listOf(GraphNode("n", "节点", anchor = anchor)), emptyList())
    }

    private fun await(fixture: GraphMcpFixture, condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (System.nanoTime() < deadline) {
            var done = false
            fixture.onEdt { done = condition() }
            if (done) return
            Thread.sleep(10)
        }
        fail("工具窗口后台更新未完成")
    }
}
