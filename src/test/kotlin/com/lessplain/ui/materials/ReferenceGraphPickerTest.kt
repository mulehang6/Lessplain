package com.lessplain.ui.materials

import com.intellij.ui.OnePixelSplitter
import com.lessplain.core.UnderstandingCore
import com.lessplain.diagram.UnderstandingDiagram
import com.lessplain.diagram.interaction.selectUnderstandingNode
import com.lessplain.model.GraphNode
import com.lessplain.model.UnderstandingGraph
import com.lessplain.storage.*
import com.lessplain.tutorial.TutorialContext
import com.lessplain.tutorial.TutorialMcpFixture
import com.lessplain.tutorial.TutorialResourceState
import com.lessplain.tutorial.catalog.TutorialCatalogTree
import com.lessplain.ui.history.HistoryPanel
import java.awt.Component
import java.awt.Container
import java.awt.event.ActionEvent
import java.awt.event.MouseEvent
import kotlin.test.*
import org.junit.jupiter.api.Test

class ReferenceGraphPickerTest {
    @Test fun `complete catalog follows the selected graph scope and acts on that scope only`() {
        TutorialMcpFixture("ReferenceGraphPickerScopes").use { fixture ->
            val tutorials = fixture.tutorials
            tutorials.store.saveContext(TutorialContext("ctx_ref_picker", "问题", emptyList()))
            val material = tutorials.create("ctx_ref_picker", "正文", "说明", TutorialResourceState())
            val graph = UnderstandingCore(fixture.graphs.repository).present(
                4, "scope-picker", "流程", UnderstandingGraph(listOf(GraphNode("one", "开始"), GraphNode("two", "结束")), emptyList()), "root",
            )
            val lesson = TutorialReferenceTarget(TutorialReferenceKind.FILE, material.id)
            val whole = GraphReferenceTarget(graph.id)
            val first = GraphReferenceTarget(graph.id, "one")
            lateinit var picker: ReferenceGraphPicker
            val opened = mutableListOf<TutorialReferenceTarget>()
            val changed = mutableListOf<Pair<MaterialReference, Boolean>>()
            fixture.onEdt {
                tutorials.catalog.placeNew(material.id, material.title, listOf("目录"))
                picker = ReferenceGraphPicker(fixture.graphs, lesson, { true }, { material.title },
                    { link, add -> changed.add(link to add) }, {}, opened::add)
            }
            try {
                fixture.graphs.repository.addMaterialReference(MaterialReference(first, lesson))
                await(fixture) { children(picker).filterIsInstance<HistoryPanel>().first().records.list.model.size > 0 }
                fixture.onEdt {
                    val list = children(picker).filterIsInstance<HistoryPanel>().first().records.list
                    list.selectedIndex = 0
                    list.actionMap.get("open").actionPerformed(ActionEvent(list, 0, "open"))
                }
                await(fixture) { children(picker).any { it is UnderstandingDiagram } }
                fixture.onEdt {
                    val view = children(picker).filterIsInstance<UnderstandingDiagram>().first()
                    val catalog = children(picker).filterIsInstance<TutorialCatalogTree>().first()
                    assertEquals(setOf("one"), view.referencedNodes())
                    assertNotNull(catalog.tree.selectionPath, "进入图时应定位发起选择的教程")
                    catalog.openSelection()
                    assertEquals(MaterialReference(whole, lesson) to true, changed.single())

                    view.selectUnderstandingNode("one", notify = true)
                    catalog.openSelection()
                    assertEquals(listOf(lesson), opened)

                    view.selectUnderstandingNode("two", notify = true)
                    catalog.openSelection()
                    assertEquals(MaterialReference(GraphReferenceTarget(graph.id, "two"), lesson) to true, changed.last())

                    val split = children(picker).filterIsInstance<OnePixelSplitter>().first()
                    assertEquals(1, split.dividerWidth)
                    split.setSize(840, 460)
                    split.doLayout()
                    val left = requireNotNull(split.firstComponent)
                    val right = requireNotNull(split.secondComponent)
                    assertTrue(left.x + left.width < right.x)
                    assertTrue(right.x + right.width <= split.width)

                    view.setSize(560, 320)
                    view.doLayout()
                    val header = view.header
                    assertFalse(header.referenceButton.isVisible)
                    header.label.dispatchEvent(MouseEvent(header.label, MouseEvent.MOUSE_ENTERED, 0, 0, 2, 2, 0, false))
                    assertTrue(header.referenceButton.isVisible)
                    header.referenceButton.doClick()
                    assertNull(view.currentNodeId)
                    catalog.openSelection()
                    assertEquals(MaterialReference(whole, lesson) to true, changed.last())
                }
            } finally { fixture.onEdt { picker.close() } }
        }
    }

    private fun children(component: Component): Sequence<Component> = sequence {
        yield(component)
        if (component is Container) component.components.forEach { yieldAll(children(it)) }
    }

    private fun await(fixture: TutorialMcpFixture, condition: () -> Boolean) {
        val deadline = System.nanoTime() + 5_000_000_000L
        while (System.nanoTime() < deadline) {
            var ready = false
            fixture.onEdt { ready = condition() }
            if (ready) return
            Thread.sleep(10)
        }
        error("等待引用弹窗加载超时")
    }
}
