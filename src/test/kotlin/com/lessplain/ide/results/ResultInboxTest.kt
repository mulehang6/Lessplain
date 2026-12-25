package com.lessplain.ide.results

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ResultInboxTest {
    @Test
    fun `existing graph targets remain readable`() {
        var saved = """{"pending":[{"key":"record:old","recordId":"old","createdAt":1,"notified":true},{"key":"answer:old","recordId":"old","questionId":"old-question","createdAt":2}],"seenKeys":["record:old","answer:old"]}"""
        val inbox = ResultInbox({ saved }, { saved = it })
        assertEquals(listOf("record:old"), inbox.pending().map { it.key })
    }

    @Test
    fun `pending results survive recreation and viewed results cannot be re-enqueued by a retry`() {
        var saved: String? = null
        fun inbox() = ResultInbox({ saved }, { saved = it })
        val first = PendingResult("record:one", "one", null, 1)
        val second = PendingResult("record:two", "two", "question-two", 2)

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
