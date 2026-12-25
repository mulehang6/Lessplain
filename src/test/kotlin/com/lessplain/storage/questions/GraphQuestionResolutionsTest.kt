package com.lessplain.storage.questions

import com.lessplain.core.UnderstandingCore
import com.lessplain.model.ExpansionRef
import com.lessplain.model.GraphNode
import com.lessplain.model.GraphQuestionResolution
import com.lessplain.model.UnderstandingGraph
import com.lessplain.model.UnderstandingInputException
import com.lessplain.storage.UnderstandingRepository
import com.lessplain.storage.records.deleteRootRecord
import com.lessplain.storage.records.editPendingQuestion
import com.lessplain.storage.records.expansions
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class GraphQuestionResolutionsTest {
    @TempDir lateinit var directory: Path

    private val graph = UnderstandingGraph(
        listOf(GraphNode("target", "提问节点", "concept"), GraphNode("other", "另一个节点", "concept")),
        emptyList(),
    )
    private val revised = graph.copy(nodes = listOf(graph.nodes.first().copy(label = "补充解释"), graph.nodes.last()))

    @Test fun `invalid or cancelled destinations roll back the graph write`() {
        UnderstandingRepository(directory).use { repo ->
            val core = UnderstandingCore(repo)
            val root = core.present(4, "root", "概览", graph, "root")
            val foreign = core.present(4, "foreign", "另一张图", graph, "root")
            val context = core.captureContext(root.id, "target")
            val question = core.prepareQuestion("这里为什么？", context.token).question
            val wrongEntry = ExpansionRef(root.id, 1, "node", "other")

            assertFailsWith<UnderstandingInputException> {
                core.revise(4, "foreign-revision", foreign.question, revised, foreign.id, 1, resolvesQuestionId = question.id)
            }
            assertFailsWith<UnderstandingInputException> {
                core.present(4, "wrong-child", "子图", graph, "expand", context.token,
                    expandFrom = wrongEntry, resolvesQuestionId = question.id)
            }
            assertFailsWith<UnderstandingInputException> {
                core.revise(4, "unchanged", root.question, graph, root.id, 1, resolvesQuestionId = question.id)
            }
            assertEquals(1, repo.getRecord(foreign.id).revision)
            assertTrue(repo.expansions(root.id).isEmpty())
            assertEquals("pending", repo.getQuestion(question.id).status)
            repo.cancelPendingQuestion(question.id)
            assertFailsWith<UnderstandingInputException> {
                core.revise(4, "late", root.question, revised, root.id, 1, resolvesQuestionId = question.id)
            }
            assertEquals(1, repo.getRecord(root.id).revision)
            assertEquals("cancelled", repo.getQuestion(question.id).status)
        }
    }

    @Test fun `edits during preparation keep the newer question pending`() {
        UnderstandingRepository(directory).use { repo ->
            val core = UnderstandingCore(repo)
            val root = core.present(4, "root", "概览", graph, "root")
            val question = core.prepareQuestion("原问题", core.captureContext(root.id, "target").token).question
            val editing = UnderstandingCore(repo, prepareGraph = {
                repo.editPendingQuestion(question.id, "更新后的问题")
                it
            })
            assertFailsWith<UnderstandingInputException> {
                editing.revise(4, "changed", root.question, revised, root.id, 1, resolvesQuestionId = question.id)
            }
            assertEquals(1, repo.getRecord(root.id).revision)
            assertEquals("更新后的问题", repo.getQuestion(question.id).text)
            assertNull(repo.getQuestion(question.id).resolution)
        }
    }

    @Test fun `legacy text answer can be replaced by a subgraph with an atomic receipt`() {
        UnderstandingRepository(directory).use { repo ->
            val core = UnderstandingCore(repo)
            val root = core.present(4, "root", "概览", graph, "root")
            val context = core.captureContext(root.id, "target")
            val question = core.prepareQuestion("旧问题", context.token).question
            repo.write { db ->
                db.prepareStatement("INSERT INTO answers(id,question_id,answer_text,data) VALUES('legacy',?,'旧文字','{}')").use {
                    it.setString(1, question.id)
                    it.executeUpdate()
                }
                db.prepareStatement("UPDATE questions SET status='answered' WHERE id=?").use {
                    it.setString(1, question.id)
                    it.executeUpdate()
                }
            }
            val origin = ExpansionRef(root.id, 1, "node", "target")
            fun create() = core.present(4, "child", "回答", graph, "expand", context.token,
                expandFrom = origin, resolvesQuestionId = question.id)
            val saved = create()
            assertEquals("旧问题", saved.question)
            assertEquals(saved, create())
            assertEquals(saved.id, repo.expansions(root.id).single().childId)
            assertEquals(GraphQuestionResolution(saved.id, 1), repo.getQuestion(question.id).resolution)
            assertEquals("answered", repo.getQuestion(question.id).status)
            assertFailsWith<UnderstandingInputException> {
                core.revise(4, "duplicate", root.question, revised, root.id, 1, resolvesQuestionId = question.id)
            }
            assertEquals(1, repo.getRecord(root.id).revision)
        }
    }

    @Test fun `an independent source question belongs to its graph result on deletion`() {
        UnderstandingRepository(directory).use { repo ->
            val core = UnderstandingCore(repo)
            val source = core.captureContext()
            val question = core.prepareQuestion("独立源码问题", source.token).question
            val saved = core.present(4, "root-answer", "回答", graph, "root", source.token, resolvesQuestionId = question.id)
            assertEquals(GraphQuestionResolution(saved.id, 1), repo.getQuestion(question.id).resolution)
            repo.deleteRootRecord(saved.id)
            assertFailsWith<UnderstandingInputException> { repo.getQuestion(question.id) }
        }
    }
}
