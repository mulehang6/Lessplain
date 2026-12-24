package com.lessplain.mcp

import com.intellij.openapi.fileEditor.FileEditorManager
import com.lessplain.core.graph.SourceNode
import com.lessplain.ide.uiRead
import com.lessplain.model.nodeDetails
import kotlin.test.*
import kotlinx.serialization.json.*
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
                    {"nodes":[{"id":"run","label":"依次调用","sourceId":"$first","evidenceIds":["end","start"],
                     "detailFiles":[{"id":"flow","title":"执行顺序","steps":[
                        {"id":"a","title":"结束","body":"调用 after 完成清理","evidenceId":"end"},
                        {"id":"b","title":"准备","body":"初始化","evidenceId":"start"}]},
                        {"id":"options","title":"异常处理","steps":[{"id":"a","title":"失败时","body":"判断是否需要清理"}]}]}],
                     "edges":[],"evidence":[{"id":"start","sourceId":"$first","note":"准备"},
                     {"id":"end","sourceId":"$second","note":"结束"}]}
                """))
            })
            val record = fixture.graphs.repository.getRecord(graph.getValue("id").jsonPrimitive.content)
            val pages = record.graph.nodeDetails().getValue("run")
            assertEquals(2, pages.size)
            val details = pages.first().steps
            val reread = fixture.call("lessplain_graph_read", buildJsonObject { put("id", record.id) })
            assertEquals(graph["graph"], reread["graph"])
            assertEquals(listOf("结束", "准备"), details.map { it.title })
            assertEquals("Flow.txt:3", details.first().location)
            fixture.onEdt { uiRead {
                FileEditorManager.getInstance(fixture.project).selectedTextEditor?.selectionModel?.removeSelection()
                fixture.graphs.selectDetail(SourceNode(record, "run"), details.first(), navigate = false)
            } }
            val frozen = fixture.graphs.captureCurrentContext()
            assertEquals("run", frozen.nodeId)
            assertEquals("after()", frozen.anchor?.focusedText)
            assertEquals(details.first().context, frozen.detail)
            val binding = com.lessplain.ide.source.question.SourceNodeBinding(record.id, record.revision, "run", "依次调用",
                emptyList(), details.first().context)
            val question = com.lessplain.ide.source.question.captureSourceQuestion(
                fixture.graphs.repository, fixture.graphs.core, binding, details.first().anchor,
            )
            question.submit(fixture.graphs.repository, fixture.graphs.core, "为什么这样清理？")
            val pending = fixture.call("lessplain_graph_read", buildJsonObject {
                put("id", record.id)
                put("view", "questions")
            })["items"]!!.jsonArray.single().jsonObject
            assertEquals("为什么这样清理？", pending["text"]!!.jsonPrimitive.content)
            val detail = pending["context"]!!.jsonObject["detail"]!!.jsonObject
            assertEquals("调用 after 完成清理", detail["body"]!!.jsonPrimitive.content)
            val node = record.graph.nodes.single()
            assertEquals("before()", node.anchor?.focusedText)
            assertEquals("after()", fixture.graphs.selectedAnchor(record, node)?.focusedText)
            assertEquals(node.anchor, fixture.graphs.selectedAnchor(record.copy(revision = 2), node))
            assertEquals(node.anchor, fixture.graphs.selectedAnchor(record.copy(id = "other"), node))
            fixture.onEdt { uiRead { fixture.graphs.dismissDetail(details.first()) } }
            assertEquals(node.anchor, fixture.graphs.selectedAnchor(record, node))
        }
    }
}
