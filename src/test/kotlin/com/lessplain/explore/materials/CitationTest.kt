package com.lessplain.explore.materials

import com.lessplain.mcp.GraphMcpFixture
import com.lessplain.storage.recordHeaders
import com.lessplain.storage.records.deleteRootRecord
import com.lessplain.storage.records.getRecordVersion
import com.lessplain.storage.records.updateDisplayTitle
import kotlin.test.*
import kotlinx.serialization.json.*
import org.junit.jupiter.api.Test

class CitationTest {
    @Test fun twoQuestionsReuseOneFrozenNode() {
        GraphMcpFixture("ReuseNode").use { f ->
            val id = f.source().getValue("sourceId")
            fun create(title: String, source: JsonElement, ref: JsonElement? = null, context: String? = null) = buildJsonObject {
                put("contextId", context ?: f.graphs.core.captureContext().token)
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
            val firstGraph = f.graphs.repository.getRecord(origin)
            val chosen = assertNotNull(inspectMaterial(f.project, firstGraph, firstGraph.graph.nodes.single()))
            val handoff = f.graphs.reuse(chosen, "谁消费这个流？")
            val evidence = f.call("lessplain_graph_read", buildJsonObject {
                put("view", "evidence")
                put("id", origin)
                put("query", "flow")
            })
            val second = f.call("lessplain_graph_create",
                create(handoff.getValue("question") as String, evidence.getValue("sourceId"),
                    evidence.getValue("citation"), handoff.getValue("contextId") as String))
            val graph = f.graphs.repository.getRecord(second.getValue("id").jsonPrimitive.content)
            assertNull(graph.parentId)
            assertEquals(handoff.getValue("contextId") as String, graph.contextToken)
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
            assertEquals(2, f.graphs.repository.recordHeaders("", 0, 0).total)
            f.graphs.repository.updateDisplayTitle(origin, "新版标题")
            val pinned = f.graphs.related(graph, node, false).first()
            assertTrue(pinned.origin && pinned.historical)
            assertEquals(1, pinned.record.revision)
            f.graphs.repository.deleteRootRecord(origin)
            val orphan = assertNotNull(inspectMaterial(f.project, graph, node))
            assertEquals("原图已删除", orphan.reason)
            assertFails { f.graphs.reuse(orphan, "新问题") }
        }
    }
}
