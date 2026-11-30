package com.lessplain.ide.results

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ResultInboxTest {
    @Test
    fun `reading one step preserves sibling steps and answers across restart`() {
        var saved: String? = null
        fun inbox() = ResultInbox({ saved }, { saved = it })
        val result = PendingResult("tutorial:new", null, null, 1, targetKind = ResultTargetKind.TUTORIAL,
            tutorialId = "tut_new", unreadStepIds = setOf("one", "two"))
        inbox().register(result)
        inbox().register(result.copy(key = "tutorial:answer", annotationId = "q1", stepId = "one", unreadStepIds = null))
        assertTrue(inbox().markTutorialViewed("tut_new", stepId = "one"))
        assertEquals(listOf(setOf("two"), setOf("answer:q1")), inbox().pending().map { it.unreadTutorialRows() })
        assertFalse(inbox().register(result))
        assertFalse(inbox().markTutorialViewed("tut_new"))
        assertTrue(inbox().markTutorialViewed("tut_new", "q1"))
        assertTrue(inbox().removeTutorialSteps("tut_new", setOf("two")))
        assertTrue(inbox().pending().isEmpty())
    }

    @Test
    fun `legacy graph and tutorial targets retain independent unread state`() {
        var saved = """{"pending":[{"key":"record:old","recordId":"old","createdAt":1,"notified":true}],"seenKeys":["record:old"]}"""
        val inbox = ResultInbox({ saved }, { saved = it })
        assertEquals(ResultTargetKind.GRAPH, inbox.pending().single().targetKind)
        val created = PendingResult("tutorial:create", null, null, 2, targetKind = ResultTargetKind.TUTORIAL, tutorialId = "tut_1")
        val answered = created.copy(key = "tutorial:answer", createdAt = 3, isUpdate = true, annotationId = "q_a", stepId = "one")
        assertTrue(inbox.register(created))
        assertTrue(inbox.register(answered))
        assertEquals("教程已创建", resultNotificationTitle(listOf(created)))
        assertEquals("问题已答复", resultNotificationTitle(listOf(answered)))
        inbox.markTutorialViewed("tut_1")
        assertEquals(listOf("record:old", answered.key), inbox.pending().map { it.key })
        inbox.markTutorialViewed("tut_1", "q_a")
        assertEquals(listOf("record:old"), inbox.pending().map { it.key })
    }

    @Test
    fun `pending results survive recreation and viewed results cannot be re-enqueued by a retry`() {
        var saved: String? = null
        fun inbox() = ResultInbox({ saved }, { saved = it })
        val first = PendingResult("record:one", "one", null, 1)
        val second = PendingResult("answer:two", null, "question-two", 2)

        assertTrue(inbox().register(first))
        assertTrue(inbox().register(second))
        assertEquals(listOf(first, second), inbox().pending())

        inbox().markViewed(second.key)
        assertEquals(listOf(first), inbox().pending())
        assertFalse(inbox().register(second))
        assertEquals(listOf(first), inbox().pending())
    }

    @Test
    fun `notification state is retained while results stay unread`() {
        var saved: String? = null
        val inbox = ResultInbox({ saved }, { saved = it })
        val first = PendingResult("record:one", "one", null, 1)
        val second = PendingResult("record:two", "two", null, 2)
        inbox.register(first)
        inbox.register(second)
        inbox.markNotified(setOf(first.key, second.key))

        val restarted = ResultInbox({ saved }, { saved = it })
        assertTrue(restarted.pending().all { it.notified })
        restarted.markViewed(second.key)
        assertEquals(listOf(first.key), restarted.pending().map { it.key })
    }

    @Test
    fun `deleting a root clears unread descendant targets`() {
        var saved: String? = null
        val inbox = ResultInbox({ saved }, { saved = it })
        inbox.register(PendingResult("record:root", "root", null, 1))
        inbox.register(PendingResult("record:child", "child", "question", 2))
        inbox.register(PendingResult("record:other", "other", null, 3))
        inbox.removeDeleted(setOf("root", "child"), setOf("question"))
        assertEquals(listOf("record:other"), ResultInbox({ saved }, { saved = it }).pending().map { it.key })
    }

    @Test
    fun `notification title distinguishes new and updated graphs after restart`() {
        var saved: String? = null
        val inbox = ResultInbox({ saved }, { saved = it })
        inbox.register(PendingResult("record:root", "root", null, 1))
        inbox.register(PendingResult("record:child", "child", "question", 2, isUpdate = true))
        val restored = ResultInbox({ saved }, { saved = it }).pending()

        assertEquals("新增理解图", resultNotificationTitle(restored.take(1)))
        assertEquals("理解图已更新", resultNotificationTitle(restored.takeLast(1)))
        assertEquals("理解图有新增和更新", resultNotificationTitle(restored))
    }
}
