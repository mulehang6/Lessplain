package com.lessplain.ui

import com.intellij.openapi.util.Disposer
import com.intellij.ui.OnePixelSplitter
import com.lessplain.diagram.interaction.selectUnderstandingNode
import com.lessplain.ide.canvas.PanelPage
import com.lessplain.ide.uiRead
import com.lessplain.model.GraphNode
import com.lessplain.model.UnderstandingGraph
import com.lessplain.storage.GraphReferenceTarget
import com.lessplain.storage.MaterialReference
import com.lessplain.storage.TutorialReferenceKind
import com.lessplain.storage.TutorialReferenceTarget
import com.lessplain.storage.addMaterialReference
import com.lessplain.tutorial.TutorialContext
import com.lessplain.tutorial.TutorialMcpFixture
import com.lessplain.tutorial.TutorialReferenceBadges
import com.lessplain.tutorial.TutorialResourceState
import com.lessplain.tutorial.editor.prepareTutorialEditor
import com.lessplain.ui.canvas.PanelCanvasView
import java.awt.Component
import java.awt.Container
import java.util.concurrent.TimeUnit
import javax.swing.JPanel
import javax.swing.JTree
import javax.swing.tree.DefaultMutableTreeNode
import javax.swing.tree.TreePath
import kotlin.test.*
import org.junit.jupiter.api.Test

class UnderstandingPanelTest {
    @Test fun `native panel keeps the search document through actual asynchronous refreshes`() {
        TutorialMcpFixture("LessplainNativePanelSearch").use { fixture ->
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
        TutorialMcpFixture("LessplainNativePanelCanvas").use { fixture ->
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
        TutorialMcpFixture("LessplainNativePanelClose").use { fixture ->
            val root = fixture.graphs.core.present(4, "root", "关闭", sourceGraph(fixture), "root")
            lateinit var panel: UnderstandingPanel
            fixture.onEdt { uiRead {
                fixture.graphs.showRoot(root)
                panel = UnderstandingPanel(fixture.graphs)
                Disposer.dispose(panel)
                fixture.graphs.notifyChanged()
            } }
            // 队列屏障交付后，已经关闭的面板不能被迟到结果重新填充。
            val done = java.util.concurrent.CountDownLatch(1)
            fixture.graphs.readBackground({ Unit }) { done.countDown() }
            assertTrue(done.await(10, TimeUnit.SECONDS))
            fixture.onEdt { assertEquals(0, panel.componentCount); assertNull(panel.canvas) }
        }
    }

    @Test fun `split preserves each view and opens references in their existing destination`() {
        TutorialMcpFixture("LessplainSplitPanel").use { fixture ->
            val graph = sourceGraph(fixture)
            val first = fixture.graphs.core.present(4, "first", "第一张图", graph, "root")
            val linked = fixture.graphs.core.present(4, "linked", "被引用的图", graph, "root")
            fixture.tutorials.store.saveContext(TutorialContext("ctx_split", "分屏", emptyList()))
            val tutorial = fixture.tutorials.create("ctx_split", "对照教程",
                "<!-- lessplain:step one -->\n\n## 第一步\n\n<!-- lessplain:step two -->\n\n## 第二步", TutorialResourceState())
            lateinit var panel: UnderstandingPanel
            lateinit var splitter: OnePixelSplitter
            fixture.onEdt { uiRead {
                fixture.graphs.showRoot(first)
                panel = UnderstandingPanel(fixture.graphs)
                splitter = panel.components.single() as OnePixelSplitter
            } }
            try {
                await(fixture) { panel.canvas != null }
                lateinit var canvas: PanelCanvasView
                fixture.onEdt {
                    canvas = assertNotNull(panel.canvas)
                    assertFalse(splitter.secondComponent.isVisible)
                    fixture.graphs.togglePanelSplit()
                }
                await(fixture) { splitter.secondComponent.isVisible }
                fixture.onEdt { uiRead {
                    panel.setSize(620, 600)
                    panel.doLayout()
                    splitter.proportion = 0.65f
                    splitter.doLayout()
                    assertTrue(splitter.firstComponent.height > splitter.secondComponent.height)
                    assertTrue(splitter.firstComponent.y + splitter.firstComponent.height < splitter.secondComponent.y)
                    val view = panel.showTutorial(tutorial.id, null)
                    view.steps.select("two")
                    assertSame(canvas, panel.canvas)
                    fixture.graphs.openGraphReference(GraphReferenceTarget(linked.id, "n"))
                    fixture.tutorials.navigation.openDetail(tutorial.id, null)
                    assertSame(view, panel.tutorialPanel?.view)
                } }
                await(fixture) { fixture.graphs.panelRecordId == linked.id && panel.canvas != null && panel.canvas !== canvas }
                fixture.onEdt {
                    canvas = assertNotNull(panel.canvas)
                    assertEquals("n", fixture.graphs.activeNodeId)
                    assertEquals("two", panel.tutorialPanel?.view?.steps?.stepId)
                    fixture.graphs.panelDisplay.focus(tutorial = true)
                    fixture.graphs.togglePanelSplit()
                }
                await(fixture) { !splitter.firstComponent.isVisible }
                fixture.onEdt {
                    assertEquals(PanelPage.TUTORIAL, fixture.graphs.panelPage)
                    fixture.graphs.togglePanelSplit()
                }
                await(fixture) { splitter.firstComponent.isVisible }
                fixture.onEdt { uiRead {
                    assertEquals(0.65f, splitter.proportion)
                    assertSame(canvas, panel.canvas)
                    assertEquals("two", panel.tutorialPanel?.view?.steps?.stepId)
                    prepareTutorialEditor(fixture.tutorials, tutorial.id)
                    fixture.tutorials.navigation.openInEditor(tutorial.id)
                    assertNull(panel.tutorialPanel)
                    assertSame(canvas, panel.canvas)
                    fixture.tutorials.navigation.moveToPanel(tutorial.id)
                    assertEquals("two", panel.tutorialPanel?.view?.steps?.stepId)
                    assertSame(canvas, panel.canvas)
                    fixture.tutorials.navigation.revealReference(TutorialReferenceTarget(TutorialReferenceKind.STEP, tutorial.id, "two"))
                    assertNull(panel.tutorialPanel)
                    assertSame(canvas, panel.canvas)
                    assertEquals(PanelPage.CANVAS, fixture.graphs.panelDisplay.graphPage)
                    assertEquals(PanelPage.TUTORIALS, fixture.graphs.panelPage)
                    fixture.graphs.showHistory()
                } }
                await(fixture) { panel.canvas == null }
                fixture.onEdt {
                    assertTrue(splitter.secondComponent.isVisible)
                    assertEquals(PanelPage.TUTORIALS, fixture.graphs.panelDisplay.tutorialPage)
                }
            } finally { fixture.onEdt { Disposer.dispose(panel) } }
        }
    }

    @Test fun `split links graph selection and bubble steps in both directions`() {
        TutorialMcpFixture("LessplainSplitReferences").use { fixture ->
            val original = sourceGraph(fixture)
            val graph = original.copy(nodes = original.nodes + original.nodes.single().copy(id = "other", label = "另一节点"))
            val record = fixture.graphs.core.present(4, "split", "引用联动", graph, "root")
            fixture.tutorials.store.saveContext(TutorialContext("ctx_links", "分屏引用", emptyList()))
            val tutorial = fixture.tutorials.create("ctx_links", "对照教程",
                "<!-- lessplain:step one -->\n\n## 第一步\n\n<!-- lessplain:step two -->\n\n## 第二步", TutorialResourceState())
            val first = TutorialReferenceTarget(TutorialReferenceKind.STEP, tutorial.id, "one")
            val second = TutorialReferenceTarget(TutorialReferenceKind.STEP, tutorial.id, "two")
            fixture.graphs.repository.addMaterialReference(MaterialReference(GraphReferenceTarget(record.id, "n"), first))
            fixture.graphs.repository.addMaterialReference(MaterialReference(GraphReferenceTarget(record.id, "other"), second))
            lateinit var panel: UnderstandingPanel
            lateinit var tree: JTree
            fixture.onEdt { uiRead {
                fixture.graphs.showRoot(record, "n")
                fixture.graphs.togglePanelSplit()
                panel = UnderstandingPanel(fixture.graphs)
                val splitter = panel.components.single() as OnePixelSplitter
                tree = children(splitter.secondComponent).filterIsInstance<JTree>().single()
            } }
            fun path(label: String) = (tree.model.root as DefaultMutableTreeNode).preorderEnumeration().asSequence()
                .filterIsInstance<DefaultMutableTreeNode>().first { it.toString() == label }.let { TreePath(it.path) }
            fun marked(path: TreePath): Boolean {
                val cell = tree.cellRenderer.getTreeCellRendererComponent(tree, path.lastPathComponent,
                    false, false, true, tree.getRowForPath(path), false) as JPanel
                return cell.components.filterIsInstance<TutorialReferenceBadges>().single().direct.isVisible
            }
            try {
                await(fixture) { panel.canvas != null && marked(path("第一步")) }
                fixture.onEdt { uiRead {
                    val diagram = assertNotNull(panel.canvas).diagram
                    assertTrue(tree.getRowForPath(path("第一步")) >= 0, "上方选中节点会展开通往引用步骤的路径")
                    assertFalse(marked(path("第二步")))
                    tree.selectionPath = path("第二步").parentPath
                    assertEquals(setOf("n", "other"), diagram.referencedNodes())
                    tree.selectionPath = path("第二步")
                    assertEquals(setOf("other"), diagram.referencedNodes())
                    assertEquals("n", diagram.currentNodeId)
                    assertTrue(marked(path("第一步")))
                    assertNull(panel.tutorialPanel)
                    diagram.selectUnderstandingNode("other", notify = true)
                } }
                await(fixture) { marked(path("第二步")) && !marked(path("第一步")) }
                fixture.onEdt { uiRead {
                    assertNull(fixture.tutorials.sourceBubble, "图选中步骤只定位目录")
                    val bounds = assertNotNull(tree.getPathBounds(path("第二步")))
                    tree.dispatchEvent(java.awt.event.MouseEvent(tree, java.awt.event.MouseEvent.MOUSE_CLICKED, 0, 0,
                        bounds.x + 1, bounds.y + 1, 1, false, java.awt.event.MouseEvent.BUTTON1))
                    val previous = assertNotNull(fixture.tutorials.sourceBubble).previous.action
                    previous.actionPerformed(com.intellij.openapi.actionSystem.AnActionEvent.createEvent(
                        previous, com.intellij.openapi.actionSystem.DataContext.EMPTY_CONTEXT, null,
                        "LessplainTest", com.intellij.openapi.actionSystem.ActionUiKind.NONE, null,
                    ))
                } }
                await(fixture) { panel.canvas?.diagram?.currentNodeId == "n" && marked(path("第一步")) }
                fixture.onEdt {
                    assertEquals(path("第一步"), tree.selectionPath)
                    assertNull(panel.tutorialPanel)
                    fixture.graphs.panelDisplay.focus(tutorial = false)
                    fixture.graphs.togglePanelSplit()
                }
                await(fixture) { panel.canvas?.diagram?.referencedNodes()?.isEmpty() == true && !marked(path("第二步")) }
            } finally { fixture.onEdt { Disposer.dispose(panel) } }
        }
    }

    @Test fun `reopening split discards graph navigation from the previous split`() {
        TutorialMcpFixture("LessplainSplitReopen").use { fixture ->
            val graph = sourceGraph(fixture)
            val initial = fixture.graphs.core.present(4, "initial", "当前图", graph, "root")
            val destination = fixture.graphs.core.present(4, "destination", "引用图", graph, "root")
            val target = GraphReferenceTarget(destination.id, "n")
            fixture.onEdt { uiRead {
                val service = fixture.graphs
                service.showRoot(initial, "n")
                service.panelDisplay.ensureSplit()
                lateinit var publish: (Result<Pair<GraphReferenceTarget, com.lessplain.model.UnderstandingRecord>?>) -> Unit
                GraphTutorialSplitBinding(
                    service, fixture.tutorials, { null }, { null }, { error("不应打开目录") }, { emptyList() },
                    readLinkedGraph = { _, complete -> publish = complete; AutoCloseable {} },
                ).use { binding ->
                    binding.syncGraph("tutorial", "step")
                    service.panelDisplay.toggleSplit()
                    service.panelDisplay.toggleSplit()
                    publish(Result.success(target to destination))
                    assertEquals(initial.id, service.panelRecordId)

                    binding.syncGraph("tutorial", "step")
                    publish(Result.success(target to destination))
                    assertEquals(destination.id, service.panelRecordId)
                }
            } }
        }
    }

    private fun children(component: Component): Sequence<Component> =
        sequenceOf(component) + if (component is Container) component.components.asSequence().flatMap(::children) else emptySequence()

    private fun sourceGraph(fixture: TutorialMcpFixture): UnderstandingGraph {
        val code = "fun run(): Flow<Event> = TODO()"
        fixture.source(code)
        val anchor = com.lessplain.model.SourceAnchor("Flow.txt", null, code, com.lessplain.storage.sha256(code), 1)
        return UnderstandingGraph(listOf(GraphNode("n", "节点", anchor = anchor)), emptyList())
    }

    private fun await(fixture: TutorialMcpFixture, condition: () -> Boolean) {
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
