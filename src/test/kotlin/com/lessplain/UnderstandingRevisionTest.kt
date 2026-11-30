package com.lessplain

import com.lessplain.core.UnderstandingCore
import com.lessplain.ide.source.LocationStatus
import com.lessplain.ide.source.matchAnchorText
import com.lessplain.model.BrowseState
import com.lessplain.model.GraphEdge
import com.lessplain.model.GraphNode
import com.lessplain.model.SourceAnchor
import com.lessplain.model.UnderstandingGraph
import com.lessplain.model.UnderstandingInputException
import com.lessplain.model.UnderstandingRevisionConflict
import com.lessplain.storage.UnderstandingRepository
import com.lessplain.storage.sha256
import com.lessplain.storage.updateDisplayTitle
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class UnderstandingRevisionTest {
    @TempDir lateinit var root: Path

    @Test
    fun `revision preserves identity questions and browse state`() {
        UnderstandingRepository(root).use { repository ->
            val core = UnderstandingCore(repository)
            val original = core.present(4, "create", "如何登录？", graph("if (ok)"), "root")
            val titled = repository.updateDisplayTitle(original.id, "登录全链路")
            val context = core.captureContext(titled.id, "decision")
            val question = core.prepareQuestion("为什么检查？", context.token).question
            val browse = BrowseState(titled.id, nodeId = "decision", staticPath = listOf("pass"), zoom = 1.4,
                panX = 12.0, panY = 24.0, hasPan = true)
            repository.saveBrowseState(browse)

            val revisedGraph = graph("if (ok) {\n    login()\n}")
            val revised = core.revise(4, "revise", titled.question, revisedGraph, titled.id, titled.revision)

            assertEquals(titled.id, revised.id)
            assertEquals(titled.revision + 1, revised.revision)
            assertEquals(titled.displayTitle, revised.displayTitle)
            assertEquals(titled.createdAt, revised.createdAt)
            assertEquals(revisedGraph, repository.getRecord(titled.id).graph)
            assertEquals(question.id, repository.questionsForRecord(titled.id).single().id)
            assertEquals(browse, repository.getBrowseState(titled.id))
            assertEquals(revised, core.revise(4, "revise", titled.question, revisedGraph, titled.id, titled.revision))
            assertFailsWith<UnderstandingInputException> {
                core.revise(4, "revise", titled.question, graph("if (ok) { login() }"), titled.id, titled.revision)
            }

            val conflict = assertFailsWith<UnderstandingRevisionConflict> {
                core.revise(4, "stale", titled.question, graph("if (ok) { login() }"), titled.id, titled.revision)
            }
            assertEquals(revised.revision, conflict.currentRevision)
            assertFailsWith<UnderstandingInputException> {
                core.revise(4, "changed-node", titled.question,
                    revisedGraph.copy(nodes = revisedGraph.nodes.dropLast(1) + GraphNode("other", "另一步"),
                        edges = listOf(GraphEdge("pass", "decision", "other", "control_flow"))),
                    titled.id, revised.revision)
            }
            assertEquals(revised.revision, repository.getRecord(titled.id).revision)
        }
    }

    @Test
    fun `multiline revised anchor resolves from its first line`() {
        val content = "class Login {\n    fun check() {\n        if (ok) {\n            login()\n        }\n    }\n}\n"
        val block = "if (ok) {\n            login()\n        }"
        val anchor = SourceAnchor("src/Login.kt", "Login.check", block, sha256(content), 3)
        val located = matchAnchorText(anchor, content) { "Login.check" }
        assertEquals(LocationStatus.EXACT, located.location)
        assertEquals(content.indexOf(block), located.offset)
    }

    private fun graph(anchorText: String) = UnderstandingGraph(
        nodes = listOf(
            GraphNode("decision", "检查", anchor = SourceAnchor("src/Login.kt", "Login.check", anchorText, "hash", 1)),
            GraphNode("done", "完成"),
        ),
        edges = listOf(GraphEdge("pass", "decision", "done", "control_flow")),
    )
}
