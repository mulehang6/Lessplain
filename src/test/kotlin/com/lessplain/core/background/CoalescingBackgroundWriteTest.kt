package com.lessplain.core.background

import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class CoalescingBackgroundWriteTest {
    @Test fun `updates never write on the caller and only latest pending state per record is saved in order`() {
        val reads = mutableListOf<() -> Unit>()
        val completions = mutableListOf<(Result<Unit>) -> Unit>()
        val persisted = mutableListOf<Int>()
        val writer = CoalescingBackgroundWrite<String, Int>(
            { read, done -> reads += read; completions += done; AutoCloseable {} }, persisted::add,
            { throw AssertionError(it) },
        )
        writer.submit("a", 1)
        writer.submit("a", 2)
        writer.submit("a", 3)
        writer.submit("b", 4)
        assertTrue(persisted.isEmpty())
        assertEquals(1, reads.size)
        completions[0](runCatching(reads[0]))
        completions[1](runCatching(reads[1]))
        assertEquals(listOf(1, 3, 4), persisted)
        writer.close()
    }

    @Test fun `a failed record does not discard the other records in its batch`() {
        val work = mutableListOf<() -> Unit>()
        val persisted = mutableListOf<Int>()
        val failures = mutableListOf<Throwable>()
        val problem = IllegalStateException("write failed")
        CoalescingBackgroundWrite<String, Int>(
            { write, done -> work += { done(runCatching(write)) }; AutoCloseable {} },
            { if (it == 2) throw problem else persisted.add(it) },
            failures::add,
        ).use { writer ->
            writer.submit("a", 1)
            writer.submit("a", 2)
            writer.submit("b", 3)
            work[0]()
            work[1]()

            assertEquals(listOf(1, 3), persisted)
            assertEquals(listOf<Throwable>(problem), failures)
        }
    }
}
