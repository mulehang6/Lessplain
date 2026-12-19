package com.lessplain.mcp

import com.intellij.openapi.fileEditor.FileEditorManager
import com.lessplain.core.graph.SourceNode
import com.lessplain.ide.uiRead
import com.lessplain.model.nodeDetails
import kotlinx.serialization.json.*
import kotlin.test.*
import org.junit.jupiter.api.Test

class GraphInputsTest {
    @Test fun `source selection graph details and frozen question share the project store`() {
        GraphMcpFixture("GraphDetailOrigins").use { fixture ->
            assertEquals(setOf("lessplain_context", "lessplain_source_resolve", "lessplain_graph_create",
                "lessplain_graph_read", "lessplain_graph_update", "lessplain_graph_delete"), fixture.toolNames)
            val code = "fun run() {\n    before()\n    after()\n}"
            val first = fixture.source(code, "before()").getValue("sourceId").jsonPrimitive.content
            fun resolve(focus: String) = buildJsonObject {
                put("path", "Flow.txt")
                put("context", code)
                put("focus", focus)
            }
            val second = fixture.call("lessplain_source_resolve", resolve("after()")).getValue("sourceId").jsonPrimitive.content
            assertTrue(fixture.invoke("lessplain_source_resolve", resolve("()")).isError)
            val context = fixture.call("lessplain_context", buildJsonObject { put("question", "执行顺序") })
            assertEquals(first, context.getValue("sourceId").jsonPrimitive.content)
            val id = context.getValue("contextId").jsonPrimitive.content
            assertEquals(context, fixture.call("lessplain_context", buildJsonObject { put("contextId", id) }))
            val graph = fixture.call("lessplain_graph_create", buildJsonObject {
                put("contextId", id)
                put("title", "执行顺序")
                put("graph", Json.parseToJsonElement("""
                    {"nodes":[{"id":"run","label":"依次调用","sourceId":"$first","evidenceIds":["end","start"]}],
                     "edges":[],"evidence":[{"id":"start","sourceId":"$first","note":"准备"},
                     {"id":"end","sourceId":"$second","note":"结束"}]}
                """))
            })
            val record = fixture.graphs.repository.getRecord(graph.getValue("id").jsonPrimitive.content)
            val details = record.graph.nodeDetails().getValue("run")
            assertEquals(listOf("结束", "准备"), details.map { it.title })
            assertEquals("Flow.txt:3", details.first().location)
            fixture.onEdt { uiRead {
                FileEditorManager.getInstance(fixture.project).selectedTextEditor?.selectionModel?.removeSelection()
                fixture.graphs.selectDetail(SourceNode(record, "run"), details.first(), navigate = false)
            } }
            val frozen = fixture.graphs.captureCurrentContext()
            assertEquals("run", frozen.nodeId)
            assertEquals("after()", frozen.anchor?.focusedText)
            val node = record.graph.nodes.single()
            assertEquals("before()", node.anchor?.focusedText)
            assertEquals("after()", fixture.graphs.selectedAnchor(record, node)?.focusedText)
            assertEquals(node.anchor, fixture.graphs.selectedAnchor(record.copy(revision = 2), node))
            assertEquals(node.anchor, fixture.graphs.selectedAnchor(record.copy(id = "other"), node))
        }
    }
}
