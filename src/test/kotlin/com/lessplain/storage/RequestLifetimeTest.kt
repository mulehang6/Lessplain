package com.lessplain.storage

import com.lessplain.core.UnderstandingCore
import com.lessplain.model.*
import com.lessplain.storage.records.deleteRootRecord
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/** 删除、重试与来源读取交错时，回执和来源必须仍服从同一事务边界。 */
class RequestLifetimeTest {
    @TempDir lateinit var root: Path
    private val graph = UnderstandingGraph(listOf(GraphNode("n", "节点")), emptyList())

    @Test fun `preparation failure replays a concurrently committed response`() {
        UnderstandingRepository(root).use { repository ->
            val preparing = CountDownLatch(1)
            val committed = CountDownLatch(1)
            Executors.newSingleThreadExecutor().use { pool ->
                val first = pool.submit<String> {
                    repository.requestPrepared("same", "create", "payload", {
                        preparing.countDown()
                        check(committed.await(5, TimeUnit.SECONDS))
                        error("question consumed by the successful retry")
                    }) { _, _ -> error("must replay") }
                }
                assertTrue(preparing.await(5, TimeUnit.SECONDS))
                repository.request("same", "create", "payload") { "saved" }
                committed.countDown()
                assertEquals("saved", first.get(5, TimeUnit.SECONDS))
            }
        }
    }

    @Test fun `deleted origin rejects late contexts and questions even when a snapshot is retained elsewhere`() {
        UnderstandingRepository(root).use { repository ->
            val core = UnderstandingCore(repository)
            val record = core.present(4, "root", "起始问题", graph, "root")
            val context = core.captureContext(record.id, "n")
            // 独立根图仍引用原快照，不能因此允许向已删除的来源追加问题。
            val other = core.present(4, "other", "另一张图", graph, "root", context.token)
            repository.deleteRootRecord(record.id)
            assertEquals(context, repository.getContext(context.token))
            assertFailsWith<UnderstandingInputException> { repository.putContext(context.copy(token = "late")) }
            assertFailsWith<UnderstandingInputException> { core.prepareQuestion("迟到的问题", context.token) }
            assertFailsWith<UnderstandingInputException> {
                core.present(4, "late-child", "迟到的子图", graph, "explicit", context.token, parentId = other.id)
            }
            assertTrue(repository.questionsPage(null, "", false, 0, 100).items.isEmpty())
        }
    }

    @Test fun `question owner must match frozen source and graph answer retry cannot revive a deleted graph`() {
        UnderstandingRepository(root).use { repository ->
            val core = UnderstandingCore(repository)
            val record = core.present(4, "root", "问题", graph, "root")
            val context = core.captureContext(record.id, "n")
            val question = core.prepareQuestion("为什么", context.token).question
            assertFailsWith<UnderstandingInputException> {
                repository.saveQuestion(question.copy(id = "wrong", ownerRecordId = null))
            }
            val explained = graph.copy(nodes = graph.nodes.map { it.copy(label = "原图中的答复") })
            fun answer() = core.revise(4, "answer", record.question, explained, record.id, record.revision,
                resolvesQuestionId = question.id)
            val resolved = answer()
            assertEquals(resolved, answer())
            assertEquals(resolved.revision, repository.getQuestion(question.id).resolution?.revision)
            repository.deleteRootRecord(record.id)
            assertFailsWith<UnderstandingInputException> { answer() }
        }
    }
}
