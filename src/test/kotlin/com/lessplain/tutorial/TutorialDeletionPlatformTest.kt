package com.lessplain.tutorial

import com.intellij.openapi.fileEditor.FileEditorManager
import com.lessplain.ide.uiRead
import com.lessplain.tutorial.editor.TutorialEditorView
import com.lessplain.tutorial.editor.prepareTutorialEditor
import java.nio.file.Files
import kotlin.test.*
import kotlinx.serialization.json.*
import org.junit.jupiter.api.Test

class TutorialDeletionPlatformTest {
    @Test fun `closing project immediately after confirming deletion drains without waiting for UI`() {
        val fixture = TutorialMcpFixture("LessplainImmediateClose")
        val service = fixture.tutorials
        service.store.saveContext(TutorialContext("ctx", "问题", emptyList()))
        val record = service.create("ctx", "待清理", "确认后马上关闭", TutorialResourceState())
        val directory = fixture.storeRoot.resolve(record.id)
        fixture.onEdt {
            try {
                service.catalog.place(record.id, record.title, null)
                service.deleteConfirmed(record.id)
            } finally {
                fixture.close()
            }
        }
        assertTrue(service.store.isDeleted(record.id))
        assertFalse(Files.exists(directory))
        assertTrue(service.catalog.snapshot().none { it.tutorialId == record.id })
    }

    @Test fun `MCP retries cannot recreate deleted tutorial or replay old edits resources and answers`() {
        TutorialMcpFixture("LessplainTutorialDeletionMcp").use { fixture ->
            val context = fixture.call("lessplain_context", buildJsonObject { put("question", "学习") })["contextId"]!!.jsonPrimitive.content
            val create = buildJsonObject { put("contextId", context); put("title", "删除测试"); put("markdown", "删除测试正文") }
            val result = fixture.call("lessplain_tutorial_create", create)
            val id = result["tutorial"]!!.jsonObject["id"]!!.jsonPrimitive.content
            val edit = buildJsonObject { put("id", id); put("expectedRevision", 1); put("edits", buildJsonArray { add(buildJsonObject { put("find", "正文"); put("replace", "修改") }) }) }
            fixture.call("lessplain_tutorial_update", edit)
            val simulation = buildJsonObject {
                put("id", id); put("expectedRevision", 0)
                putJsonObject("simulation") {
                    put("id", "s"); put("language", "kotlin"); put("code", "println(1)")
                    putJsonArray("scenarios") { addJsonObject {
                        put("id", "a"); put("label", "场景"); putJsonArray("steps") { addJsonObject {
                            putJsonArray("highlightLines") { add(1) }; put("caption", "输出")
                        } }
                    } }
                }
            }
            fixture.call("lessplain_tutorial_update", simulation)
            val question = fixture.tutorials.annotationDraft(id, 0, 2, "question").copy(text = "为什么", status = "pending", contextId = context)
            fixture.tutorials.store.createAnnotation(question)
            val answer = buildJsonObject { putJsonObject("answer") { put("questionId", question.id); put("markdown", "删除前回答") } }
            fixture.call("lessplain_tutorial_update", answer)
            val stale = fixture.invoke("lessplain_tutorial_delete", buildJsonObject { put("id", id); put("expectedRevision", 1) })
            assertEquals("REVISION_CONFLICT", stale.structuredContent!!["error"]!!.jsonObject["code"]!!.jsonPrimitive.content)
            assertEquals(2, fixture.tutorials.store.record(id).revision)
            val delete = buildJsonObject { put("id", id); put("expectedRevision", 2) }
            assertEquals(fixture.call("lessplain_tutorial_delete", delete), fixture.call("lessplain_tutorial_delete", delete))
            for ((name, args) in listOf("lessplain_tutorial_create" to create, "lessplain_tutorial_update" to edit, "lessplain_tutorial_update" to simulation, "lessplain_tutorial_update" to answer)) {
                val retry = fixture.invoke(name, args)
                assertTrue(retry.isError, name)
                assertEquals("DELETED", retry.structuredContent!!["error"]!!.jsonObject["code"]!!.jsonPrimitive.content, name)
            }
            assertTrue(fixture.tutorials.store.list().isEmpty())
            val reveal = fixture.invoke("lessplain_tutorial_read", buildJsonObject { put("id", id) })
            assertTrue(reveal.isError)
            assertFalse(Files.exists(fixture.storeRoot.resolve(id)))
        }
    }

    @Test fun `confirmed deletion closes every editor view before cleanup and releases cached document`() {
        TutorialMcpFixture("LessplainTutorialDeletionViews").use { fixture ->
            val service = fixture.tutorials
            service.store.saveContext(TutorialContext("ctx", "问题", emptyList()))
            val record = service.create("ctx", "删除打开教程", "原始正文", TutorialResourceState())
            lateinit var first: TutorialEditorView
            lateinit var second: TutorialEditorView
            fixture.onEdt { uiRead {
                prepareTutorialEditor(service, record.id)
                service.open(record.id)
                first = TutorialEditorView(fixture.project, record.id)
                second = TutorialEditorView(fixture.project, record.id)
                assertSame(first.editor.document, second.editor.document)
                service.deleteConfirmed(record.id)
                assertTrue(first.editor.isDisposed); assertTrue(second.editor.isDisposed)
                assertTrue(FileEditorManager.getInstance(fixture.project).openFiles.filterIsInstance<TutorialVirtualFile>().none { it.tutorialId == record.id })
            } }
            val deadline = System.nanoTime() + 5_000_000_000L
            while (!service.store.isDeleted(record.id) && System.nanoTime() < deadline) Thread.sleep(10)
            service.store.flush()
            assertTrue(service.store.isDeleted(record.id))
            fixture.onEdt { uiRead { assertFailsWith<TutorialProblem> { service.document(record.id) } } }
            assertFalse(Files.exists(fixture.storeRoot.resolve(record.id)))
        }
    }
}
