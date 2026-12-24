package com.lessplain.mcp

import com.lessplain.storage.recordHeaders
import com.lessplain.storage.records.deleteRootRecord
import kotlin.test.*
import kotlinx.serialization.json.*
import org.junit.jupiter.api.Test

/** 通过真实 MCP 工具反射器检查外层缓存不能绕过图库的删除墓碑。 */
class GraphMcpLifetimeTest {
    @Test fun `deleted graphs and consumed feedback cannot be recovered through cached tool replies`() {
        GraphMcpFixture("GraphMcpLifetime").use { fixture ->
            val source = fixture.source()
            val sourceId = source.getValue("sourceId").jsonPrimitive.content
            val context = fixture.graphs.core.captureContext()
            val create = buildJsonObject {
                put("contextId", context.token); put("title", "测试图")
                put("graph", buildJsonObject {
                    put("nodes", buildJsonArray { add(buildJsonObject { put("id", "n"); put("label", "节点"); put("sourceId", sourceId) }) })
                    put("edges", buildJsonArray {})
                })
            }
            val created = fixture.call("lessplain_graph_create", create)
            val id = created.getValue("id").jsonPrimitive.content
            val revise = buildJsonObject {
                put("id", id); put("expectedRevision", 1); put("graph", create.getValue("graph"))
            }
            fixture.call("lessplain_graph_update", revise)
            val frozen = fixture.graphs.core.captureContext(id, "n")
            val question = fixture.graphs.core.prepareQuestion("测试反馈", frozen.token).question
            val feedback = buildJsonObject { put("feedbackIds", buildJsonArray { add(question.id) }) }
            fixture.call("lessplain_graph_update", feedback)
            fixture.graphs.repository.deleteRootRecord(id)
            assertTrue(fixture.invoke("lessplain_graph_create", create).isError)
            assertTrue(fixture.invoke("lessplain_graph_update", revise).isError)
            assertTrue(fixture.invoke("lessplain_graph_update", feedback).isError)
            assertTrue(fixture.graphs.repository.recordHeaders("", 0, 100).items.isEmpty())
        }
    }
}
