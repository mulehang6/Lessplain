package com.lessplain.mcp

import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.fileEditor.FileEditorManager
import com.lessplain.ide.uiRead
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class McpSourceIssuesTest {
    @Test fun `reads report only broken anchors after unsaved source edits`() {
        GraphMcpFixture("LessplainMcpSourceIssues").use { fixture ->
            val changed = "fun changed() = 1"
            val stable = "fun stable() = 2"
            fixture.source("$changed\n$stable", changed)
            fun sourceId(text: String) = fixture.call("lessplain_source_resolve", buildJsonObject {
                put("path", "Flow.txt")
                put("context", text)
                put("focus", text)
            }).getValue("sourceId").jsonPrimitive.content
            val changedId = sourceId(changed)
            val stableId = sourceId(stable)
            val contextId = fixture.call("lessplain_context", buildJsonObject {
                put("question", "比较两段代码")
            }).getValue("contextId").jsonPrimitive.content
            val graph = fixture.call("lessplain_graph_create", buildJsonObject {
                put("contextId", contextId)
                put("title", "两段源码")
                put("graph", kotlinx.serialization.json.Json.parseToJsonElement(
                    """{"nodes":[{"id":"changed","label":"第一段","sourceId":"$changedId"},{"id":"stable","label":"第二段","sourceId":"$stableId"}],"edges":[]}""",
                ))
            })
            val graphId = graph.getValue("id").jsonPrimitive.content
            fun read(tool: String, id: String) = fixture.call(tool, buildJsonObject { put("id", id) })
            fun sources(data: JsonObject) = data.getValue("sources").jsonArray.map { it.jsonObject }
                .associateBy { it.getValue("focus").jsonPrimitive.content }
            val graphBefore = sources(read("lessplain_graph_read", graphId))
            for (entry in graphBefore.values) assertFalse("sourceIssue" in entry)

            fixture.onEdt { uiRead {
                val document = checkNotNull(FileEditorManager.getInstance(fixture.project).selectedTextEditor).document
                WriteCommandAction.runWriteCommandAction(fixture.project) {
                    document.replaceString(changed.lastIndex, changed.length, "300")
                }
            } }

            val graphAfter = sources(read("lessplain_graph_read", graphId))
            assertContains(graphAfter.getValue(changed).getValue("sourceIssue").jsonPrimitive.content, "找不到对应证据")
            assertEquals(graphBefore.getValue(stable), graphAfter.getValue(stable))
        }
    }
}
