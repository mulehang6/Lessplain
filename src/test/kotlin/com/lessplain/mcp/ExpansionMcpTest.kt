package com.lessplain.mcp

import com.intellij.openapi.util.Disposer
import com.lessplain.core.graph.graphHierarchyEntries
import com.lessplain.diagram.createUnderstandingDiagram
import com.lessplain.diagram.geometry.LayoutDirection
import com.lessplain.diagram.interaction.expansionActionAt
import com.lessplain.diagram.layout.layoutUnderstandingGraph
import com.lessplain.diagram.render.DiagramNodePainter
import com.lessplain.ide.uiRead
import com.lessplain.model.ExpansionRef
import com.lessplain.model.evidenceByNode
import com.lessplain.storage.records.getRecordVersion
import java.awt.Point
import kotlin.test.*
import kotlinx.serialization.json.*
import org.junit.jupiter.api.Test

class ExpansionMcpTest {
    private val concept = """{"id":"n","label":"发布","kind":"concept"}"""

    @Test fun conceptsAreExplicitAndCannotCarrySourceFields() {
        val cases = listOf(
            NodeInput("n", "发布", "missing", "concept") to "sourceId",
            NodeInput("n", "发布", kind = "concept", evidenceIds = listOf("e")) to "evidenceIds",
            NodeInput("n", "发布", kind = "concept", citation = com.lessplain.model.GraphCitation("r", 1, "n")) to "citation",
            NodeInput("n", "发布", kind = "concept", detailFiles = listOf(com.lessplain.model.DetailFile("a", "a", emptyList()))) to "detailFiles",
        )
        for ((node, field) in cases) {
            val problem = assertFailsWith<GraphInputProblem> { GraphInput(listOf(node), emptyList()).toUnderstanding() }
            assertEquals("graph.nodes[0].$field", problem.field)
        }
    }

    @Test fun toolCallsReadMixedGraphsAndExpandFrozenEdgesWithoutCreatingQuestions() {
        GraphMcpFixture("LessplainExpansions").use { f ->
            val service = f.graphs
            val src = f.source().getValue("sourceId").jsonPrimitive.content
            val token = service.core.captureContext().token
            fun graph(node: String) = Json.parseToJsonElement("""{"nodes":[$node],"edges":[]}""")
            fun create(value: JsonElement, title: String, from: JsonObject? = null, ctx: String = token) = buildJsonObject {
                put("contextId", ctx)
                put("graph", value)
                put("title", title)
                if (from != null) put("expandFrom", from)
            }
            val createTool = "lessplain_graph_create"
            val readTool = "lessplain_graph_read"
            val pure = f.call(createTool, create(graph(concept), "概览"))
            assertTrue(pure.getValue("sources").jsonArray.isEmpty())
            val missing = f.invoke(createTool, create(graph("""{"id":"n","label":"遗漏"}"""), "遗漏"))
            assertEquals("graph.nodes[0].sourceId", missing.structuredContent!!.getValue("error")
                .jsonObject.getValue("field").jsonPrimitive.content)
            val mixed = Json.parseToJsonElement("""{"nodes":[$concept,{"id":"m","label":"写入","sourceId":"$src"}],
                "edges":[{"id":"e","from":"n","to":"m","label":"提交"}]}""")
            val root = f.call(createTool, create(mixed, "发布流程"))
            val id = root.getValue("id").jsonPrimitive.content
            val owner = service.repository.getRecord(id)
            assertTrue(owner.graph.evidenceByNode().getValue("n").isEmpty())
            assertEquals(1, owner.graph.evidenceByNode().getValue("m").size)
            val ref = ExpansionRef(id, 1, "edge", "e")
            val edge = service.core.captureContext(id, staticPath = listOf("e"), expandFrom = ref)
            val context = f.call("lessplain_context", buildJsonObject { put("contextId", edge.token) })
            val source = context.getValue("graphContext").jsonObject
            assertEquals("e", source.getValue("staticPath").jsonArray.single().jsonPrimitive.content)
            val entry = source.getValue("expandFrom").jsonObject
            assertTrue(context.getValue("sources").jsonArray.isEmpty())
            val args = create(graph(concept), "边展开", entry, edge.token)
            val child = f.call(createTool, args)
            assertEquals(child, f.call(createTool, args))
            assertEquals(entry, child["expandFrom"])
            fun append(target: JsonObject, edges: String = "[]") = buildJsonObject {
                put("id", target.getValue("id"))
                put("expectedRevision", target.getValue("revision"))
                put("appendRegion", Json.parseToJsonElement("""{
                    "nodes":[{"id":"retry","label":"发送失败后等待重试","kind":"concept"}],
                    "edges":$edges,
                    "clusters":[{"id":"errors","label":"失败处理","nodeIds":["retry"]}]
                }"""))
            }
            val update = "lessplain_graph_update"
            assertTrue(f.invoke(update, append(root)).isError)
            assertTrue(f.invoke(update, append(child, """[{"id":"bad","from":"n","to":"retry"}]""")).isError)
            val augmented = f.call(update, append(child))
            assertEquals(augmented, f.call(update, append(child)))
            assertEquals(entry, augmented["expandFrom"])
            val body = augmented.getValue("graph").jsonObject
            assertEquals(2, body.getValue("clusters").jsonArray.size)
            assertEquals(child["graph"]!!.jsonObject["nodes"]!!.jsonArray.single(), body["nodes"]!!.jsonArray.first())
            assertTrue(body["edges"]!!.jsonArray.isEmpty())
            assertTrue(f.invoke(update, append(augmented)).isError)
            assertEquals("ALREADY_EXISTS", f.invoke(createTool, create(graph(concept), "冲突", entry))
                .structuredContent!!.getValue("error").jsonObject["code"]!!.jsonPrimitive.content)
            val node = JsonObject(entry + mapOf("kind" to JsonPrimitive("node"), "id" to JsonPrimitive("n")))
            assertTrue(f.invoke(createTool, create(graph(concept), "来源不符", node, edge.token)).isError)
            f.call(createTool, create(graph(concept), "节点展开", node))
            assertTrue(service.repository.questionsForRecord(id).isEmpty())
            val read = f.call(readTool, buildJsonObject { put("id", id) })
            assertEquals(2, read.getValue("expansions").jsonArray.size)
            assertEquals(root["graph"], read["graph"])
            val entries = graphHierarchyEntries(service.repository, id)
            val layout = layoutUnderstandingGraph(owner.graph, LayoutDirection.VERTICAL)
            f.onEdt { uiRead {
                val diagram = createUnderstandingDiagram(owner)
                try {
                    var destination = -1
                    diagram.expansions.bind(service, null, entries) { destination = it }
                    assertEquals(setOf("n"), diagram.expansions.available)
                    assertEquals("复制展开请求", diagram.expansions.node("m")?.label)
                    diagram.layout = layout
                    fun hit(id: String): String? {
                        val bounds = DiagramNodePainter.expansionBounds(layout.nodes.getValue(id).bounds)
                        diagram.centerX = bounds.centerX
                        diagram.centerY = bounds.centerY
                        return diagram.expansionActionAt(Point(0, 0))
                    }
                    assertEquals("n", hit("n"))
                    assertNull(hit("m"))
                    diagram.hoveredNodeId = "m"
                    assertEquals("m", hit("m"))
                    val action = diagram.expansions.edge("e")!!
                    val reordered = entries.reversed()
                    diagram.expansions.bind(service, null, reordered) { destination = it }
                    action.perform()
                    assertEquals(child["id"]!!.jsonPrimitive.content, reordered[destination].layers.single().recordId)
                    assertEquals("e", diagram.expansions.selectedEdge)
                    diagram.expansions.node("n")!!.perform()
                    assertEquals("node", reordered[destination].layers.single().origin?.kind)
                    assertNull(diagram.expansions.selectedEdge)
                } finally { Disposer.dispose(diagram) }
                service.select(owner, "m", navigateSource = true)
                service.select(owner, "n", navigateSource = true)
            } }
            f.onEdt { assertNull(service.sourceLocationMessage) }
            val captured = service.captureCurrentContext()
            assertEquals("n", captured.nodeId)
            assertNull(captured.anchor)
            val editor = f.call("lessplain_context", buildJsonObject { put("question", "编辑器提问") })
            assertEquals(src, editor["sourceId"]!!.jsonPrimitive.content)
            val revision = f.call("lessplain_graph_update", buildJsonObject {
                put("id", id); put("expectedRevision", 1); put("graph", mixed)
            })
            assertEquals(2, revision.getValue("expansions").jsonArray.size)
            assertNotNull(service.repository.getRecordVersion(id, 1)?.basis)
            assertEquals("REVISION_CONFLICT", f.invoke(createTool, create(graph(concept), "迟到", entry))
                .structuredContent!!.getValue("error").jsonObject["code"]!!.jsonPrimitive.content)
        }
    }
}
