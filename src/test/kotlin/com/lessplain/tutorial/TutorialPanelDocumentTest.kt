package com.lessplain.tutorial

import com.lessplain.ui.materials.TutorialPanel
import kotlin.test.*
import kotlinx.serialization.json.*
import org.junit.jupiter.api.Test

class TutorialPanelDocumentTest {
    @Test
    fun `full panel shares canonical document and reads legacy panel progress`() {
        TutorialMcpFixture("ExplanationPanel").use { fixture ->
            fixture.source()
            val context = fixture.call("lessplain_context", buildJsonObject { put("question", "细讲") })["contextId"]!!.jsonPrimitive.content
            val tutorial = fixture.call("lessplain_tutorial_create", buildJsonObject {
                put("contextId", context); put("title", "细讲"); put("markdown", "# 标题\n\n原有正文和上下文。")
            })["tutorial"]!!.jsonObject["id"]!!.jsonPrimitive.content
            fixture.onEdt {
                fixture.tutorials.store.saveReading(tutorial, TutorialReadingState(caret = 1))
                val panel = TutorialPanel(fixture.graphs, tutorial, back = {})
                try {
                    assertSame(fixture.tutorials.document(tutorial), panel.view.editor.document)
                    panel.view.editor.caretModel.moveToOffset(4)
                    assertEquals(1, fixture.tutorials.store.reading(tutorial).caret)
                    fixture.tutorials.edit(tutorial, 1, listOf(TutorialEdit("原有正文和上下文。", "整合补问后的解释。")))
                    assertContains(panel.view.editor.document.text, "整合补问后的解释。")
                } finally { panel.close() }
                assertEquals(4, fixture.tutorials.store.reading(tutorial, panel = true).caret)
                val reopened = TutorialPanel(fixture.graphs, tutorial, back = {})
                try { assertEquals(4, reopened.view.editor.caretModel.offset) } finally { reopened.close() }
            }
        }
    }
}
