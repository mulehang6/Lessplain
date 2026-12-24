package com.lessplain.ide.source.anchor

import com.lessplain.model.Evidence
import com.lessplain.model.GraphNode
import com.lessplain.model.SourceAnchor
import com.lessplain.model.UnderstandingGraph
import com.lessplain.model.UnderstandingInputException
import com.lessplain.storage.sha256
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class GraphAnchorValidationTest {
    @Test
    fun `focus survives normalization and is rejected when out of bounds`() {
        val context = "fun submit() {\r\n    window.save()\r\n}"
        val start = context.indexOf("window")
        val focused = SourceAnchor("src/Service.kt", null, context, "",
            focusStart = start, focusEnd = start + 6)
        val prepared = validateGraphAnchors(graph(focused)) { snapshot(context) }.nodes.single().anchor!!
        assertEquals("window", prepared.focusedText)
        assertEquals(start - 1, prepared.focusStart)
        assertFailsWith<UnderstandingInputException> {
            validateGraphAnchors(graph(focused.copy(focusEnd = context.length + 1))) { snapshot(context) }
        }
        assertFailsWith<UnderstandingInputException> {
            validateGraphAnchors(graph(focused.copy(focusEnd = null))) { snapshot(context) }
        }
    }

    private val content = "class Service {\n    fun submit() { save() }\n}"
    private val anchor = SourceAnchor("src/Service.kt", "Service.submit", "fun submit() { save() }", "")
    private fun graph(value: SourceAnchor = anchor) = UnderstandingGraph(listOf(GraphNode("submit", "保存", anchor = value)), emptyList())
    private fun snapshot(text: String = content, symbol: String = "Service.submit") = AnchorSourceSnapshot(text) { symbol }

    @Test
    fun `missing version is filled from current document with actual line instead of hint`() {
        val parsed = graph(anchor.copy(lineHint = 99))
        val prepared = validateGraphAnchors(parsed) { snapshot() }
        val saved = prepared.nodes.single().anchor!!
        assertEquals(sha256(content), saved.version)
        assertEquals(2, saved.lineHint)
        assertEquals("", parsed.nodes.single().anchor!!.version)
    }

    @Test
    fun `supplied version is checked including legacy CRLF hash and normalization`() {
        val crlf = content.replace("\n", "\r\n")
        val prepared = validateGraphAnchors(graph(anchor.copy(version = "sha256:" + sha256(crlf)))) { snapshot(crlf) }
        assertEquals(sha256(content), prepared.nodes.single().anchor!!.version)
        assertFailsWith<UnderstandingInputException> {
            validateGraphAnchors(graph(anchor.copy(version = "0".repeat(64)))) { snapshot() }
        }
    }

    @Test
    fun `all invalid nodes evidence and dependencies are reported without changing input`() {
        val bad = anchor.copy(text = "missing()")
        val input = graph(bad).copy(
            nodes = graph(bad).nodes + GraphNode("empty", "缺少来源"),
            evidence = listOf(Evidence("proof", anchor.copy(path = "../outside.kt"),
                dependencies = listOf(anchor.copy(path = "missing.kt")))),
        )
        val error = assertFailsWith<UnderstandingInputException> {
            validateGraphAnchors(input) { path -> if (path == anchor.path) snapshot() else null }
        }
        for (reference in listOf("nodes[submit]", "nodes[empty]", "evidence[proof].anchor", "dependencies[0]")) {
            assertTrue(error.message!!.contains(reference), error.message)
        }
        assertEquals("", input.nodes.first().anchor!!.version)
    }

    @Test
    fun `matching hash and hint cannot bypass symbol checks or ambiguity`() {
        val fixed = anchor.copy(version = sha256(content), lineHint = 2)
        assertFailsWith<UnderstandingInputException> { validateGraphAnchors(graph(fixed)) { snapshot(symbol = "Other.submit") } }
        val repeated = content + "\n" + content
        assertFailsWith<UnderstandingInputException> {
            validateGraphAnchors(graph(anchor.copy(version = sha256(repeated), lineHint = 2))) { snapshot(repeated) }
        }
    }

    @Test
    fun `evidence-only nodes use validated evidence and each file is read once`() {
        val input = UnderstandingGraph(listOf(GraphNode("a", "保存", evidenceIds = listOf("proof"))), emptyList(),
            listOf(Evidence("proof", anchor, dependencies = listOf(anchor))))
        var reads = 0
        val prepared = validateGraphAnchors(input) { reads++; snapshot() }
        assertEquals(1, reads)
        assertEquals(2, prepared.evidence.single().anchor.lineHint)
        assertEquals(2, prepared.evidence.single().dependencies.single().lineHint)
        assertEquals(sha256(content), prepared.evidence.single().dependencies.single().version)
        assertTrue(prepared.evidence.all { it.anchor.version.isNotBlank() })
    }
}
