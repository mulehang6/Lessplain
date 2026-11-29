package com.lessplain.tutorial

import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TutorialUnreadMcpTest {
    @Test fun `durable tool receipts mark only changed steps without re-enqueueing a read step`() {
        TutorialMcpFixture("TutorialUnreadReceipts").use { fixture ->
            val store = fixture.tutorials.store
            store.saveContext(TutorialContext("ctx_read", "未读", emptyList()))
            val markdown = "<!-- lessplain:step one -->\n\n第一步\n\n<!-- lessplain:step two -->\n\n第二步"
            val created = fixture.call("lessplain_tutorial_create", buildJsonObject {
                put("contextId", "ctx_read"); put("title", "教程"); put("markdown", markdown)
            })["tutorial"]!!.jsonObject
            val id = created["id"]!!.jsonPrimitive.content
            val inbox = fixture.graphs.resultInbox
            fun pending() = inbox.pending().filter { it.tutorialId == id }.flatMap { it.unreadTutorialRows() }.toSet()
            assertEquals(setOf("one", "two"), pending())
            inbox.markTutorialViewed(id, stepId = "one")
            inbox.markTutorialViewed(id, stepId = "two")
            val edit = buildJsonObject {
                put("id", id); put("expectedRevision", created["revision"]!!.jsonPrimitive.int)
                put("edits", buildJsonArray {
                    add(buildJsonObject { put("find", "第二步"); put("replace", "第二步补充") })
                })
            }
            val update = fixture.call("lessplain_tutorial_update", edit)
            assertEquals(setOf("two"), pending())
            inbox.markTutorialViewed(id, stepId = "two")
            assertEquals(update, fixture.call("lessplain_tutorial_update", edit))
            assertTrue(pending().isEmpty())
        }
    }
}
