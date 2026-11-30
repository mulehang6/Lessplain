package com.lessplain.tutorial.editor

import com.intellij.icons.AllIcons
import com.intellij.openapi.ui.popup.JBPopup
import com.intellij.openapi.ui.popup.util.PopupUtil
import com.intellij.openapi.util.Disposer
import com.intellij.util.ui.JBUI
import com.lessplain.ide.uiRead
import com.lessplain.tutorial.SimulationScenario
import com.lessplain.tutorial.SimulationStep
import com.lessplain.tutorial.TutorialContext
import com.lessplain.tutorial.TutorialDiagram
import com.lessplain.tutorial.TutorialGraph
import com.lessplain.tutorial.TutorialMcpFixture
import com.lessplain.tutorial.TutorialNode
import com.lessplain.tutorial.TutorialResourceState
import com.lessplain.tutorial.TutorialSimulation
import com.lessplain.tutorial.reading.TutorialReadingSession
import java.awt.Component
import java.awt.Container
import java.awt.event.ActionEvent
import javax.swing.JPanel
import javax.swing.text.StyleConstants
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Test

class TutorialResourcePopupCardTest {
    @Test fun `bubble uses one row per resource and detail renders both resources inline`() {
        TutorialMcpFixture("TutorialPopupResources").use { fixture ->
            val source = fixture.source().getValue("sourceId").jsonPrimitive.content
            val store = fixture.tutorials.store
            store.saveContext(TutorialContext("ctx_resources", "资源入口", listOf(source)))
            val diagram = TutorialDiagram("delivery", TutorialGraph(listOf(TutorialNode("start", "发布", source)), emptyList()))
            val simulation = TutorialSimulation("timing", "kotlin", "println(1)\n".repeat(45),
                listOf(SimulationScenario("run", "依次执行", listOf(SimulationStep(listOf(1), "打印 1", "1\n")))))
            val markdown = """
                <!-- lessplain:step first source=$source -->

                先看发布😀。

                ![事件流向](lessplain://diagram/delivery)

                ![执行时序](lessplain://simulation/timing)

                然后看返回值。

                <!-- lessplain:step second source=$source -->

                这一步只看返回值。
            """.trimIndent()
            val record = fixture.tutorials.create("ctx_resources", "资源入口", markdown,
                TutorialResourceState(listOf(diagram), listOf(simulation)))
            fixture.onEdt { uiRead {
                val detail = TutorialEditorView(fixture.project, record.id, panel = true)
                val reading = TutorialReadingSession(fixture.tutorials, record.id, null, {}, JPanel())
                try {
                    assertEquals(1, slots(detail.preview).flatMap { descendants(it) }.filterIsInstance<TutorialDiagramView>().size)
                    assertEquals(1, slots(detail.preview).flatMap { descendants(it) }.filterIsInstance<TutorialSimulationView>().size)
                    reading.steps.select("first")
                    val bubble = assertNotNull(fixture.tutorials.sourceBubble)
                    val entries = slots(bubble.preview)
                    assertEquals(2, entries.size)
                    assertTrue(entries.all { it.preferredSize.height < JBUI.scale(64) })
                    val children = entries.flatMap { descendants(it) }
                    assertTrue(children.none { it is TutorialDiagramView || it is TutorialSimulationView })
                    val cards = children.filterIsInstance<TutorialResourcePopupCard<*, *>>()
                    assertEquals(2, cards.size)
                    assertContains(cards[0].button.accessibleContext.accessibleName, "事件流向")
                    assertContains(cards[0].button.accessibleContext.accessibleName, "1 个节点")
                    assertContains(cards[1].button.accessibleContext.accessibleName, "执行时序")
                    assertContains(cards[1].button.accessibleContext.accessibleName, "1 个情境")

                    val targetText = "然后看返回值"
                    val start = bubble.preview.text.indexOf(targetText)
                    bubble.preview.select(start, start + targetText.length)
                    val selected = assertNotNull(bubble.preview.selectedSource())
                    assertEquals(targetText, markdown.substring(selected.first, selected.last + 1))

                    reading.steps.select("second")
                    assertTrue(slots(assertNotNull(fixture.tutorials.sourceBubble).preview).isEmpty())
                } finally {
                    reading.close()
                    detail.close()
                }
            } }
        }
    }

    @Test fun `activation is lazy and releases the current view when toggled or disposed`() {
        TutorialMcpFixture("TutorialPopupLifecycle").use { fixture ->
            fixture.onEdt { uiRead {
                val views = mutableListOf<TestResourceView>()
                val popups = mutableListOf<JBPopup>()
                val card = TutorialResourcePopupCard("模拟", AllIcons.Actions.Execute, 1, "例子",
                    fallbackTitle = { "资源" },
                    summary = { "$it 个情境" },
                    createView = { TestResourceView(it).also(views::add) },
                    refreshView = { view, value -> view.value = value },
                    present = { popup, _ -> popups += popup },
                )
                try {
                    assertTrue(views.isEmpty())
                    val enter = card.button.actionMap.get("toggleResource")
                    enter.actionPerformed(ActionEvent(card.button, ActionEvent.ACTION_PERFORMED, "toggleResource"))
                    assertEquals(1, views.single().value)
                    assertContains(card.button.accessibleContext.accessibleName, "收起模拟")
                    assertSame(card.button, PopupUtil.getPopupToggleComponent(popups.single()))
                    assertTrue(views.single() in descendants(popups.single().content))
                    card.refresh(2, "更新标题")
                    assertEquals(2, views.single().value)
                    assertContains(card.button.accessibleContext.accessibleName, "更新标题")
                    card.button.doClick(0)
                    assertEquals(1, views.single().closeCount)
                    assertTrue(popups.single().isDisposed)

                    card.button.doClick(0)
                    assertEquals(2, views.last().value)
                    Disposer.dispose(popups.last())
                    assertEquals(1, views.last().closeCount)
                    assertContains(card.button.accessibleContext.accessibleName, "打开模拟")

                    card.button.doClick(0)
                    card.close()
                    assertTrue(popups.all { it.isDisposed })
                    assertTrue(views.all { it.closeCount == 1 })
                } finally { card.close() }
            } }
        }
    }

    @Test fun `project resource outlives its card and a replacement card toggles the same window`() {
        TutorialMcpFixture("TutorialPinnedResource").use { fixture ->
            fixture.onEdt { uiRead {
                val popups = fixture.tutorials.resourcePopups
                val initial = TutorialSimulation("timing", "kotlin", "println(1)", emptyList())
                val views = mutableListOf<TestResourceView>()
                val windows = mutableListOf<JBPopup>()
                fun card(value: TutorialSimulation) = TutorialResourcePopupCard("模拟", AllIcons.Actions.Execute, value, "例子",
                    fallbackTitle = { it.id }, summary = { "" },
                    createView = { TestResourceView(it.revision).also(views::add) },
                    refreshView = { view, resource -> view.value = resource.revision },
                    present = { popup, _ -> windows += popup },
                    slot = popups.simulation("tut_lesson", initial.id),
                )
                val first = card(initial)
                first.button.doClick(0)
                first.close()
                assertEquals(0, views.single().closeCount)
                val updated = initial.copy(revision = 2)
                popups.refresh("tut_lesson", TutorialResourceState(simulations = listOf(updated)))
                assertEquals(2, views.single().value)
                val next = card(updated)
                try {
                    assertContains(next.button.accessibleContext.accessibleName, "收起模拟")
                    next.button.doClick(0)
                    assertTrue(windows.single().isDisposed)
                    next.button.doClick(0)
                    popups.refresh("tut_lesson", TutorialResourceState())
                    assertTrue(windows.all { it.isDisposed })
                    assertTrue(views.all { it.closeCount == 1 })
                } finally { next.close() }
            } }
        }
    }

    private fun slots(preview: TutorialPreviewPane) = preview.model.parts.mapNotNull { part ->
        StyleConstants.getComponent(preview.styledDocument.getCharacterElement(part.from).attributes)
    }

    private fun descendants(component: Component): List<Component> = listOf(component) +
        (component as? Container)?.components.orEmpty().flatMap(::descendants)

    private class TestResourceView(var value: Int) : JPanel(), AutoCloseable {
        var closeCount = 0
            private set

        override fun close() { closeCount++ }
    }
}
