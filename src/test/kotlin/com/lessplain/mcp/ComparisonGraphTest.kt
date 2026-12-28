package com.lessplain.mcp

import com.lessplain.explore.changes.ComparisonSources
import com.lessplain.model.nodeDetails
import kotlinx.serialization.json.*
import org.junit.jupiter.api.Test
import java.nio.file.Path
import kotlin.io.path.*
import kotlin.test.*

class ComparisonGraphTest {
    @Test fun invalidCommitReportsTheSourceField() {
        GraphMcpFixture("MissingCommit").use { fixture ->
            for (commit in listOf("HEAD", "0".repeat(40))) {
                val result = fixture.invoke("lessplain_source_resolve", buildJsonObject {
                    put("commit", commit)
                    put("path", "fee.txt")
                    put("context", "rate=20")
                    put("focus", "20")
                })
                assertTrue(result.isError)
                val error = assertNotNull(result.structuredContent).getValue("error").jsonObject
                assertEquals("INVALID_INPUT", error.getValue("code").jsonPrimitive.content)
                assertEquals("commit", error.getValue("field").jsonPrimitive.content)
            }
        }
    }

    @Test fun comparisonReadsBothSidesAfterDeletionAndKeepsBasisOnRevision() {
        GraphMcpFixture("ComparisonGraph").use { fixture ->
            val root = Path.of(requireNotNull(fixture.project.basePath))
            fun git(vararg args: String): String {
                val process = ProcessBuilder("git", "-c", "user.name=Test", "-c", "user.email=test@example.invalid",
                    "-c", "commit.gpgsign=false", *args).directory(root.toFile()).redirectErrorStream(true).start()
                val output = process.inputStream.bufferedReader().use { it.readText() }
                assertEquals(0, process.waitFor(), output)
                return output.trim()
            }
            git("init", "-q")
            fun commit(value: String): String {
                root.resolve("fee.txt").writeText("price\nrate=$value\n")
                git("add", "fee.txt")
                git("commit", "-qm", value)
                return git("rev-parse", "HEAD")
            }
            val base = commit("20")
            val head = commit("30")
            root.resolve("fee.txt").deleteExisting()
            fun source(commit: String, value: String) = fixture.call("lessplain_source_resolve", buildJsonObject {
                put("commit", commit)
                put("path", "fee.txt")
                put("context", "rate=$value")
                put("focus", value)
            }).getValue("sourceId").jsonPrimitive.content
            val old = source(base, "20")
            val new = source(head, "30")
            val context = fixture.call("lessplain_context", buildJsonObject { put("question", "为何调价") })
            val overview = Json.parseToJsonElement("""
                {"nodes":[{"id":"rate","kind":"concept","label":"费率","change":{"before":"收取 20","after":"收取 30"}},
                {"id":"policy","kind":"concept","label":"新规则","change":{"after":"按新费率结算"}}],"edges":[]}
            """)
            val summary = fixture.call("lessplain_graph_create", buildJsonObject {
                put("contextId", context.getValue("contextId"))
                put("title", "分支概览")
                put("graph", overview)
                putJsonObject("basis") { put("kind", "comparison"); put("base", base); put("head", head) }
            })
            val restored = fixture.call("lessplain_graph_read", buildJsonObject { put("id", summary.getValue("id")) })
            assertTrue(restored.getValue("sources").jsonArray.isEmpty())
            val items = restored.getValue("graph").jsonObject.getValue("nodes").jsonArray
            assertEquals(overview.jsonObject["nodes"]!!.jsonArray.map { it.jsonObject["change"] },
                items.map { it.jsonObject["change"] })
            assertTrue(items.all { "sourceId" !in it.jsonObject })
            val graph = Json.parseToJsonElement("""
                {"nodes":[{"id":"n","label":"调高费率","sourceId":"$new","evidenceIds":["a","b"],
                "detailFiles":[{"id":"f","title":"费率","steps":[
                {"id":"old","title":"原费率","body":"原先为 20","evidenceId":"a"},
                {"id":"new","title":"新费率","body":"提高到 30","evidenceId":"b"}]}]}],
                "edges":[],"evidence":[{"id":"a","sourceId":"$old"},{"id":"b","sourceId":"$new"}]}
            """)
            val created = fixture.call("lessplain_graph_create", buildJsonObject {
                put("contextId", context.getValue("contextId"))
                put("title", "调价")
                put("graph", graph)
                putJsonObject("basis") { put("kind", "comparison"); put("base", base); put("head", head) }
            })
            val id = created.getValue("id").jsonPrimitive.content
            val read = fixture.call("lessplain_graph_read", buildJsonObject { put("id", id) })
            val sources = read.getValue("sources").jsonArray
            assertEquals(2, sources.size)
            assertTrue(sources.none { "sourceIssue" in it.jsonObject })
            val record = fixture.graphs.repository.getRecord(id)
            val comparison = ComparisonSources(root, requireNotNull(record.basis))
            val steps = record.graph.nodeDetails().getValue("n").single().steps
            val positions = steps.map { comparison.focus(it.anchor).location }
            assertEquals(listOf(true, false), positions.map { it.oldSide })
            assertTrue(positions.all { it.lines == 2..2 && it.column == 5 })
            assertNotNull(comparison.issue(steps.first().anchor.copy(version = "0".repeat(64))))
            val revised = fixture.call("lessplain_graph_update", buildJsonObject {
                put("id", id)
                put("expectedRevision", 1)
                put("graph", Json.parseToJsonElement(graph.toString().replace("调高费率", "费率提高到 30")))
            })
            assertEquals(base, revised.getValue("basis").jsonObject.getValue("base").jsonPrimitive.content)
            assertEquals(head, revised.getValue("basis").jsonObject.getValue("head").jsonPrimitive.content)
        }
    }
}
