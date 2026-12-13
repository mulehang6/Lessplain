package com.lessplain.explore

import com.lessplain.model.*
import com.lessplain.storage.*
import java.nio.file.Path
import kotlin.io.path.*
import kotlin.test.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class EvidenceLookupTest {
    private val a = SourceAnchor("src/Price.kt", "Price.total", "total >= 100", "abc", 2)
    private fun sample(id: String, anchor: SourceAnchor, node: String = "gate") = UnderstandingRecord(
        id, 1, null, null, "同一个标题", "", null,
        UnderstandingGraph(listOf(GraphNode(node, "门槛", anchor = anchor)), emptyList()), 0,
    )

    @Test fun localFactsNotTitlesAndFixedPageSize(@TempDir root: Path) {
        UnderstandingRepository(root).use { repo ->
            val r = sample("here", a)
            val dep = sample("consumer", a.copy(path = "cart.kt", symbol = null))
            val linked = dep.copy(graph = dep.graph.copy(
                nodes = listOf(dep.graph.nodes.single().copy(evidenceIds = listOf("d"))),
                evidence = listOf(Evidence("d", dep.graph.nodes.single().anchor!!, dependencies = listOf(a))),
            ))
            repo.write { db ->
                listOf(r, linked, sample("same", a), sample("other", a.copy(path = "src2/Price.kt")),
                    sample("symbol", a.copy(text = "total > 100")), sample("unrelated", a.copy(symbol = null, text = "width")))
                    .forEach { repo.insertRecord(db, it) }
            }
            val found = repo.sourceMatches(r.id, "gate", a, false)
            assertEquals(listOf("here", "same", "consumer", "symbol"), found.map { it.id })
            assertEquals(listOf("当前节点", "相同片段", "依赖此处", "同名符号"), found.map { it.reason })
            val edited = a.copy(version = "v2", symbol = null)
            assertTrue(repo.sourceMatches("here", "gate", edited, false).any { it.id == "same" })
            assertEquals(6, repo.sourceMatches(r.id, "gate", a, true, "同一个标题").size)
            assertFalse(repo.materialsUnder("src").any { it.id == "other" })
            assertEquals(5, repo.sourceRecords(setOf(a.path)).size)
            repo.write { db -> repeat(20) { repo.insertRecord(db, sample("copy$it", a)) } }
            val first = repo.sourceMatches(r.id, "gate", a, false)
            val next = repo.sourceMatches(r.id, "gate", a, false, offset = MATCH_PAGE)
            assertEquals(MATCH_PAGE + 1, first.size)
            assertEquals(first.last(), next.first())
            assertTrue(first.take(MATCH_PAGE).none { it in next })
            repo.deleteRootRecord("same")
            assertFalse(repo.materialsUnder("").any { it.id == "same" })
        }
    }

    @Test fun migrationBackfillsOnlyActiveVersions(@TempDir root: Path) {
        UnderstandingRepository(root).use { repo ->
            repo.write { repo.insertRecord(it, sample("one", a)) }
            repo.renameNodeLabel("one", "gate", "新标题", 1)
            // 在独立临时库构造 v4 的表结构。
            repo.write { db -> db.createStatement().use {
                it.execute("DROP TABLE source_lookup")
                it.execute("PRAGMA user_version=4")
            } }
        }
        UnderstandingRepository(root).use { repo ->
            assertEquals(2, repo.sourceMatches("one", "gate", a, false).single().revision)
            assertContains(repo.materialsUnder("").single().labels, "新标题")
            assertEquals("门槛", repo.getRecordVersion("one", 1)!!.graph.nodes.single().label)
            assertTrue(repo.databasePath.parent.listDirectoryEntries("*.before-v4-*.bak").isNotEmpty())
        }
    }

    @Test fun matchingUsesFocusedLinesNotDisambiguationContext() {
        val text = "header\nif x:\n    ok()\nfooter"
        val anchor = a.copy(text = text, version = sha256(text), focusStart = 7, focusEnd = 13)
        val hunk = Hunk(1, 1, 1, 1)
        assertTrue(hunk.touches(2, 1, anchor, text))
        assertFalse(hunk.touches(1, 1, anchor, text))
        assertFalse(hunk.touches(3, 1, anchor, text))
        assertFalse(hunk.touches(2, 1, anchor, text + "!"))
    }
}
