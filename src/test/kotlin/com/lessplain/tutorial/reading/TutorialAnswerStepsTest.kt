package com.lessplain.tutorial.reading

import com.lessplain.tutorial.markdown.tutorialSourceIds

import com.lessplain.tutorial.markdown.tutorialReadingSteps

import com.lessplain.tutorial.markdown.tutorialSteps

import com.lessplain.tutorial.TutorialAnnotation
import com.lessplain.tutorial.TutorialContext
import com.lessplain.tutorial.TutorialMcpFixture
import com.lessplain.tutorial.TutorialResourceState
import com.lessplain.tutorial.markdown.parseMarkdown
import com.lessplain.tutorial.persistence.TutorialStore
import java.nio.file.Path
import kotlin.test.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class TutorialAnswerStepsTest {
    companion object {
        private lateinit var platform: TutorialMcpFixture
        @JvmStatic @org.junit.jupiter.api.BeforeAll fun startPlatform() { platform = TutorialMcpFixture("AnswerStepParser") }
        @JvmStatic @org.junit.jupiter.api.AfterAll fun stopPlatform() { platform.close() }
    }
    @Test fun `nested questions are read before the next sibling and bubble stays inside horizontal viewport`() {
        val text = "<!-- lessplain:step a -->\n\n解释。"
        fun note(id: String, parent: String? = null) = TutorialAnnotation(id, "tut", "question", 0, 1, "引文", text = id,
            status = "answered", answer = "回答", parentId = parent, stepId = "a")
        val points = tutorialReadingSteps(text, listOf(note("first"), note("sibling"), note("child", "first")))
        assertEquals(listOf("a", "answer:first", "answer:child", "answer:sibling"), points.map { it.id })
        assertEquals(200, bubbleLeft(400, 0, 1000, 400, 12))
        assertEquals(312, bubbleLeft(100, 300, 600, 400, 12))
        assertEquals(488, bubbleLeft(1100, 300, 600, 400, 12))
        assertEquals(300, bubbleLeft(10, 300, 100, 100, 12))
    }

    @TempDir lateinit var root: Path

    @Test fun `answered steps survive reopening while old annotations stay outside the reading sequence`() {
        val text = "<!-- lessplain:step a -->\n\n原解释。\n\n<!-- lessplain:step b -->\n\n另一处。"
        var id = ""
        TutorialStore(root).use { store ->
            store.saveContext(TutorialContext("ctx", "问题", emptyList()))
            id = store.create("ctx", "教材", text, TutorialResourceState()).id
            val step = tutorialSteps(text).first()
            store.createAnnotation(TutorialAnnotation("q_first", id, "question", step.start, step.end, "原解释", text = "问题", status = "answered", answer = "回答", stepId = "a", stepSourceId = "src_frozen"))
            store.createAnnotation(TutorialAnnotation("q_old", id, "question", step.start, step.end, "旧问题", status = "answered", answer = "旧回答"))
            store.flush()
        }
        TutorialStore(root).use { store ->
            val points = tutorialReadingSteps(store.record(id).markdown, store.annotations(id))
            assertEquals(listOf("a", "answer:q_first", "b"), points.map { it.id })
            assertEquals("src_frozen", points[1].sourceId)
            assertEquals("回答", store.annotation(points[1].answerId!!).answer)
            assertEquals(text, store.record(id).markdown)
            store.deleteAnnotation("q_first")
            assertEquals(listOf("a", "b"), tutorialReadingSteps(text, store.annotations(id)).map { it.id })
        }
    }

    @Test fun `pending empty and missing owner answers never create blank or competing steps`() {
        val text = "<!-- lessplain:step a -->\n\n解释。"
        fun question(id: String, owner: String?, status: String, answer: String) = TutorialAnnotation(id, "tut", "question", 0, 1, "引文", status = status, answer = answer, stepId = owner)
        val points = tutorialReadingSteps(text, listOf(question("pending", "a", "pending", ""), question("empty", "a", "answered", ""), question("missing", "removed", "answered", "回答")))
        assertEquals(listOf("a"), points.map { it.id })
        assertEquals(0, bubbleOffset(0 until 1, 1))
        assertEquals(4, bubbleOffset(1 until 5, 10))
    }

    @Test fun `code reference metadata keeps language formatting and exact original offsets`() {
        val markdown = "```kotlin source=src_target\nval x = 1\n```"
        val block = parseMarkdown(markdown).single()
        assertEquals("kotlin", block.language)
        assertEquals("src_target", block.sourceId)
        assertEquals(markdown.indexOf("val x"), block.text.source(0))
        assertEquals(listOf("src_target"), tutorialSourceIds(markdown))
        val ordinary = parseMarkdown("```kotlin\nval x = 1\n```").single()
        assertNull(ordinary.sourceId)
    }
}
