package com.lessplain.mcp

import com.lessplain.ide.results.loadResultLocation
import com.lessplain.model.GraphEdge
import com.lessplain.model.GraphNode
import com.lessplain.model.UnderstandingGraph
import com.lessplain.storage.questions.pendingQuestionsForEdge
import com.lessplain.storage.questions.pendingQuestionsForNode
import com.lessplain.storage.questions.projectPendingQuestions
import com.lessplain.storage.records.updateDisplayTitle
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class EdgeAnnotationMcpTest {
    @Test fun `the pending queue and MCP answer retain the exact edge snapshot`() {
        GraphMcpFixture("LessplainEdgeAnnotation").use { fixture ->
            val service = fixture.graphs
            val graph = UnderstandingGraph(
                listOf(GraphNode("sync", "发布", "concept"), GraphNode("consumer", "取数据", "concept")),
                listOf(
                    GraphEdge("sync", "sync", "consumer", "control_flow", condition = "同步完成", coverage = "原调用路径"),
                    GraphEdge("async", "sync", "consumer", "control_flow", condition = "异步排队"),
                ),
            )
            val record = service.core.present(4, "root", "发布流程", graph, "root")
            val frozen = service.core.captureContext(
                record.id, edgeId = "sync", staticPath = listOf("sync"), expectedRevision = record.revision,
            )
            val note = service.core.prepareQuestion("何时才执行调用？", frozen.token).question
            val node = service.core.captureContext(record.id, "sync")
            val nodeNote = service.core.prepareQuestion("节点注释", node.token).question
            assertEquals(listOf(note.id), service.repository.pendingQuestionsForEdge(record.id, "sync").map { it.id })
            assertTrue(service.repository.pendingQuestionsForEdge(record.id, "async").isEmpty())
            assertEquals(listOf(nodeNote.id), service.repository.pendingQuestionsForNode(record.id, "sync").map { it.id })
            assertEquals("发布 → 取数据", service.repository.projectPendingQuestions().first { it.id == note.id }.locationLabel)

            service.repository.updateDisplayTitle(record.id, "已修改")
            assertFailsWith<IllegalStateException> {
                service.core.captureContext(record.id, edgeId = "sync", expectedRevision = record.revision)
            }
            val fromTool = fixture.call("lessplain_context", buildJsonObject { put("contextId", frozen.token) })
                .getValue("graphContext").jsonObject
            val source = fromTool.getValue("edgeSource").jsonObject
            val edge = source.getValue("edge").jsonObject
            assertEquals("sync", edge.getValue("id").jsonPrimitive.content)
            assertEquals("原调用路径", edge.getValue("coverage").jsonPrimitive.content)
            assertEquals("1", fromTool.getValue("recordRevision").jsonPrimitive.content)

            val retired = fixture.invoke("lessplain_graph_update", buildJsonObject {
                put("answer", buildJsonObject { put("questionId", note.id); put("markdown", "不应保存为文字答复") })
            })
            assertTrue(retired.isError)
            assertEquals("pending", service.repository.getQuestion(note.id).status)
            val answer = fixture.call("lessplain_graph_create", buildJsonObject {
                put("contextId", frozen.token)
                put("questionId", note.id)
                put("title", "同步路径")
                put("expandFrom", buildJsonObject {
                    put("recordId", record.id); put("revision", 2); put("kind", "edge"); put("id", "sync")
                })
                put("graph", kotlinx.serialization.json.Json.parseToJsonElement(
                    """{"nodes":[{"id":"after-sync","kind":"concept","label":"同步完成时执行"}],"edges":[]}"""
                ))
            })
            val reply = service.resultInbox.pending().single { it.questionId == note.id }
            val location = requireNotNull(loadResultLocation(service.repository, reply))
            assertEquals(record.id, location.rootRecordId)
            assertEquals(answer.getValue("id").jsonPrimitive.content, location.record.id)
            assertEquals("sync", location.layers.single().origin?.id)
            assertEquals("同步完成时执行", location.record.graph.nodes.single().label)
            assertNull(location.nodeId)
            val answered = fixture.call("lessplain_graph_read", buildJsonObject {
                put("id", record.id); put("view", "questions"); put("status", "answered")
            }).getValue("items").jsonArray.single().jsonObject
            assertEquals(note.id, answered.getValue("questionId").jsonPrimitive.content)
            assertEquals(location.record.id, answered.getValue("resolution").jsonObject.getValue("recordId").jsonPrimitive.content)
            assertTrue(service.repository.pendingQuestionsForEdge(record.id, "sync").isEmpty())
            assertEquals(listOf(nodeNote.id), service.repository.projectPendingQuestions().map { it.id })
        }
    }
}
