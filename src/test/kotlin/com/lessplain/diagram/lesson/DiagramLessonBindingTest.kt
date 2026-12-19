package com.lessplain.diagram.lesson

import com.lessplain.core.UnderstandingCore
import com.lessplain.diagram.UnderstandingDiagram
import com.lessplain.ide.uiRead
import com.lessplain.model.GraphNode
import com.lessplain.model.UnderstandingGraph
import com.lessplain.storage.*
import com.lessplain.tutorial.TutorialContext
import com.lessplain.tutorial.TutorialMcpFixture
import com.lessplain.tutorial.TutorialResourceState
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Test
import kotlin.test.*

class DiagramLessonBindingTest {
    @Test fun graphReferencesOpenSourceAndSkipUnlinkedStepsAcrossFiles() {
        TutorialMcpFixture("GraphLessons").use { fixture ->
            val source = fixture.source()["sourceId"]!!.jsonPrimitive.content
            val service = fixture.tutorials
            service.store.saveContext(TutorialContext("ctx_graph", "分段阅读", listOf(source)))
            val tutorials = listOf("入口", "出口").map { title ->
                service.create("ctx_graph", title,
                    "<!-- lessplain:step one source=$source -->\n第一点\n\n<!-- lessplain:step two source=$source -->\n第二点",
                    TutorialResourceState())
            }
            val repository = fixture.graphs.repository
            val record = UnderstandingCore(repository).present(4, "graph", "跟读",
                UnderstandingGraph(listOf(GraphNode("a", "匹配")), emptyList()), "root")
            val target = GraphReferenceTarget(record.id, "a")
            tutorials.forEach {
                repository.addMaterialReference(MaterialReference(target,
                    TutorialReferenceTarget(TutorialReferenceKind.STEP, it.id, "two")))
            }
            lateinit var diagram: UnderstandingDiagram
            lateinit var binding: DiagramLessonBinding
            fixture.onEdt {
                diagram = UnderstandingDiagram(record, null)
                binding = DiagramLessonBinding(diagram, fixture.graphs, mapOf("a" to target))
            }
            try {
                var ready = false
                val deadline = System.nanoTime() + 10_000_000_000L
                while (!ready && System.nanoTime() < deadline) {
                    fixture.onEdt { ready = "a" in diagram.lessons.linked }
                    if (!ready) Thread.sleep(20)
                }
                assertTrue(ready)
                fixture.onEdt { uiRead {
                    val activate = assertNotNull(diagram.lessons.activate)
                    activate(LessonHit("a"))
                    val outline = assertNotNull(diagram.lessons.outline)
                    assertEquals(tutorials.map { it.id }.toSet(), outline.route.map { it.file }.toSet())
                    assertEquals(listOf("two", "two"), outline.route.map { it.step })
                    activate(LessonHit("a", outline.visible.first { it.point != null }))
                    assertEquals(outline.route.first(), outline.selected)
                    val reader = assertNotNull(service.activeStepReader)
                    assertFalse(reader.canMove(-1))
                    assertTrue(reader.canMove(1))
                    reader.move(1)
                    assertEquals(outline.route.last(), outline.selected)
                    val next = assertNotNull(service.activeStepReader)
                    assertFalse(next.canMove(1))
                    next.move(-1)
                    assertEquals(outline.route.first(), outline.selected)
                    activate(LessonHit("a"))
                    assertNull(diagram.lessons.outline)
                    assertNull(service.activeStepReader)
                } }
            } finally {
                fixture.onEdt { binding.close(); diagram.dispose() }
            }
        }
    }
}
