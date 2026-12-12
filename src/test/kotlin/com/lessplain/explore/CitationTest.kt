package com.lessplain.explore

import com.lessplain.tutorial.TutorialMcpFixture
import com.lessplain.storage.getRecordVersion
import kotlinx.serialization.json.*
import kotlin.test.*
import org.junit.jupiter.api.Test

class CitationTest {
    @Test fun twoQuestionsReuseOneFrozenNode() {
        TutorialMcpFixture("ReuseNode").use { f ->
            val id = f.source().getValue("sourceId")
            fun create(title: String, source: JsonElement, ref: JsonElement? = null) = buildJsonObject {
                put("contextId", f.graphs.core.captureContext().token)
                put("title", title)
                put("graph", buildJsonObject {
                    put("nodes", buildJsonArray {
                        add(buildJsonObject {
                            put("id", "flow")
                            put("label", "返回值")
                            put("sourceId", source)
                            if (ref != null) put("citation", ref)
                        })
                    })
                    put("edges", buildJsonArray {})
                })
            }
            val first = f.call("lessplain_graph_create", create("返回什么？", id))
            val origin = first.getValue("id").jsonPrimitive.content
            val evidence = f.call("lessplain_graph_read", buildJsonObject {
                put("view", "evidence")
                put("id", origin)
                put("query", "flow")
            })
            val second = f.call("lessplain_graph_create",
                create("谁消费这个流？", evidence.getValue("sourceId"), evidence.getValue("citation")))
            val graph = f.graphs.repository.getRecord(second.getValue("id").jsonPrimitive.content)
            val node = graph.graph.nodes.single()
            val citation = assertNotNull(node.citation)
            assertEquals(origin, citation.recordId)
            assertEquals(node.anchor, f.graphs.repository.getRecordVersion(origin, citation.revision)?.graph?.nodes?.single()?.anchor)
            assertTrue(f.graphs.related(graph, node, false).first().origin)
            val bad = buildJsonObject {
                put("recordId", origin)
                put("revision", 99)
                put("nodeId", "flow")
            }
            assertTrue(f.invoke("lessplain_graph_create", create("失效版本", id, bad)).isError)
            assertEquals(2, f.graphs.repository.recentRecords().size)
        }
    }
}
