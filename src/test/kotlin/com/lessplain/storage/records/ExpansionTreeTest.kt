package com.lessplain.storage.records

import com.lessplain.core.UnderstandingCore
import com.lessplain.core.graph.*
import com.lessplain.diagram.layout.cache.rootClusters
import com.lessplain.ide.canvas.*
import com.lessplain.ide.results.PendingResult
import com.lessplain.ide.results.loadResultLocation
import com.lessplain.model.*
import com.lessplain.model.graph.GraphCluster
import com.lessplain.storage.UnderstandingRepository
import com.lessplain.storage.questions.cancelPendingQuestion
import com.lessplain.storage.recordHeaders
import com.lessplain.ui.canvas.historyUnreadResults
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class ExpansionTreeTest {
    @TempDir lateinit var directory: Path
    private val graph = UnderstandingGraph(
        listOf(GraphNode("a", "读取", "concept"), GraphNode("b", "完成", "concept")),
        listOf(GraphEdge("a", "a", "b", "control_flow", "同步"), GraphEdge("async", "a", "b", "control_flow", "异步")),
    )
    private val grouped = graph.copy(clusters = listOf(GraphCluster("x", "读取", listOf("a")), GraphCluster("y", "完成", listOf("b"))))
    private fun UnderstandingCore.expand(id: String, origin: ExpansionRef, token: String? = null) =
        present(4, id, "展开", grouped, "expand", token, expandFrom = origin)

    @Test fun mixedHierarchyPreservesQuestionOwnershipAndParallelEdges() {
        lateinit var route: PanelCanvasRoute
        lateinit var original: UnderstandingRecord
        lateinit var direct: UnderstandingRecord
        UnderstandingRepository(directory).use { repo ->
            val core = UnderstandingCore(repo)
            original = core.present(4, "root", "阅读", graph, "root")
            val ref = ExpansionRef(original.id, 1, "node", "a")
            direct = core.expand("direct", ref)
            assertEquals(direct, core.expand("direct", ref))
            assertEquals(2, direct.rootClusters().size)
            assertTrue(repo.questionsForRecord(original.id).isEmpty())
            assertNull(direct.questionId)
            val pending = core.prepareQuestion("原节点的问题", core.captureContext(original.id, "a").token).question
            repo.cancelPendingQuestion(pending.id)
            assertEquals(direct.id, repo.expansions(original.id).single().childId)
            val first = core.expand("first", ref.copy(kind = "edge"))
            val second = core.expand("second", ref.copy(kind = "edge", id = "async"))
            assertNotEquals(first.id, second.id)
            val children = List(2) { index ->
                val question = core.prepareQuestion("提问 $index", core.captureContext(original.id, "a").token).question
                core.present(4, "answer-$index", question.text, graph, "child", questionId = question.id)
            }
            val canvas = buildQuestionCanvas(repo, original, "a")
            assertEquals(2, canvas.clusters.size)
            assertEquals(children.toSet(), canvas.sources.values.map { it.record }.toSet())
            assertTrue(canvas.record.graph.edges.all { canvas.sources[it.from]?.record == canvas.sources[it.to]?.record })
            val owner = children.last()
            val nested = core.expand("nested", ref.copy(recordId = owner.id, kind = "edge"))
            val grand = core.expand("grand", ref.copy(recordId = nested.id))
            val path = graphHierarchyEntries(repo, original.id).single { it.layers.lastOrNull()?.recordId == grand.id }.layers
            assertEquals(listOf(original.id, nested.id, grand.id), path.map { it.recordId })
            route = PanelCanvasRoute(original.id, path)
            val notification = PendingResult("record:${grand.id}", grand.id, null, 2)
            assertEquals(path, loadResultLocation(repo, notification)?.layers)
            assertEquals(notification, historyUnreadResults(repo, setOf(original.id), listOf(notification))[original.id])
            assertEquals(3, repo.expansions(original.id).size)
            assertEquals(original, repo.getRecord(original.id))
            val changed = core.revise(4, "upd", direct.question, grouped, direct.id, 1)
            assertEquals(ref, changed.expandFrom)
            assertEquals(2, changed.rootClusters().size)
            repo.updateDisplayTitle(original.id, "标题")
            assertFailsWith<UnderstandingRevisionConflict> { core.expand("late", ref.copy(id = "b")) }
            assertFailsWith<UnderstandingInputException> { core.expand("missing", ref.copy(id = "missing", revision = 2)) }
            assertEquals(direct.id, assertFailsWith<ExistingExpansion> {
                core.expand("conflict", ref.copy(revision = 2))
            }.childId)
        }
        UnderstandingRepository(directory).use { repo ->
            val core = UnderstandingCore(repo)
            assertEquals(4, loadPanelCanvas(repo, route).size)
            val invalid = route.copy(layers = route.layers + FollowUpLayer("gone", null, direct.expandFrom))
            assertEquals(loadPanelCanvas(repo, route), recoverPanelCanvas(repo, invalid))
            val independent = core.present(4, "independent", "独立", graph, "root")
            val ids = repo.deleteRootRecord(original.id).recordIds
            assertTrue(direct.id in ids)
            assertTrue(repo.expansions(original.id).isEmpty())
            assertEquals(independent, repo.getRecord(independent.id))
            assertFailsWith<UnderstandingInputException> { core.expand("direct", direct.expandFrom!!) }
        }
    }

    @Test fun concurrencyAndFrozenOrigin() {
        UnderstandingRepository(directory).use { repo ->
            val core = UnderstandingCore(repo)
            val root = core.present(4, "root", "测试", graph, "root")
            val ref = ExpansionRef(root.id, 1, "edge", "async")
            val frozen = core.captureContext(root.id, expandFrom = ref)
            assertEquals(ref, repo.getContext(frozen.token).expandFrom)
            assertFailsWith<UnderstandingInputException> { core.expand("bad", ref.copy(id = "a"), frozen.token) }
            val fence = CyclicBarrier(2)
            val racing = UnderstandingCore(repo, prepareGraph = { fence.await(8, TimeUnit.SECONDS); it })
            val pool = Executors.newFixedThreadPool(2)
            try {
                val requests = List(2) { index -> pool.submit<String> {
                    try { racing.expand("race-$index", ref, frozen.token).id }
                    catch (failure: ExistingExpansion) { failure.childId }
                } }
                val child = requests.map { it.get(15, TimeUnit.SECONDS) }.distinct().single()
                assertEquals(child, repo.expansions(root.id).single().childId)
                assertEquals(2, repo.recordHeaders("", 0, 100).total)
            } finally { pool.shutdownNow() }
            val stale = ref.copy(id = "a")
            val changedDuringWrite = UnderstandingCore(repo, prepareGraph = {
                repo.updateDisplayTitle(root.id, "新版本")
                it
            })
            assertFailsWith<UnderstandingRevisionConflict> { changedDuringWrite.expand("late", stale) }
            assertEquals(1, repo.expansions(root.id).size)
        }
    }

    @Test fun v8IndexFailureRollsBackDerivedTablesAndLeavesTheOldVersionReadable() {
        val dbPath = UnderstandingRepository(directory).use { repo ->
            UnderstandingCore(repo).present(4, "root", "原图", graph, "root")
            repo.connect().use { db -> db.createStatement().use {
                it.execute("DROP INDEX idx_expansion_entry")
                // 用同名表制造建索引失败，检验先前已执行的派生表重建会被回滚。
                it.execute("CREATE TABLE idx_expansion_entry (marker TEXT)")
                it.execute("ALTER TABLE source_lookup ADD COLUMN old_marker TEXT")
                it.execute("PRAGMA user_version=8")
            } }
            repo.databasePath
        }
        assertFailsWith<java.sql.SQLException> { UnderstandingRepository(directory).close() }
        java.sql.DriverManager.getConnection("jdbc:sqlite:$dbPath").use { db ->
            db.createStatement().use { statement ->
                statement.executeQuery("PRAGMA user_version").use { assertTrue(it.next()); assertEquals(8, it.getInt(1)) }
                statement.executeQuery("SELECT old_marker FROM source_lookup").close()
                statement.executeQuery("SELECT question_text FROM record_versions").use {
                    assertTrue(it.next())
                    assertEquals("原图", it.getString(1))
                }
            }
        }
        assertTrue(Files.list(dbPath.parent).use { files -> files.anyMatch { "before-v8" in it.toString() } })
    }

    @Test fun v8MigrationDoesNotInventLinks() {
        lateinit var route: PanelCanvasRoute
        UnderstandingRepository(directory).use { repo ->
            val core = UnderstandingCore(repo)
            val root = core.present(4, "root", "测试", graph, "root")
            core.present(4, "legacy", "旧归属", graph, "explicit", parentId = root.id)
            val ctx = core.captureContext(root.id, "a")
            core.present(4, "reply", "旧追问", graph, "child", ctx.token)
            repo.saveBrowseState(BrowseState(root.id, "b", listOf("async")))
            route = PanelCanvasRoute(root.id, listOf(FollowUpLayer(root.id, "a")))
            repo.connect().use { db -> db.createStatement().use {
                it.execute("DROP INDEX idx_expansion_entry")
                it.execute("PRAGMA user_version=8")
            } }
        }
        UnderstandingRepository(directory).use { repo ->
            assertTrue(Files.list(repo.databasePath.parent).use { files -> files.anyMatch { "before-v8" in it.toString() } })
            assertEquals(2, loadPanelCanvas(repo, route).size)
            assertEquals(listOf("async"), repo.getBrowseState(route.rootId)?.staticPath)
            assertTrue(repo.expansions(route.rootId).isEmpty())
            assertEquals(1, repo.questionsForRecord(route.rootId).size)
            val ref = ExpansionRef(route.rootId, 1, "node", "a")
            val child = UnderstandingCore(repo).expand("child", ref)
            UnderstandingRepository(directory).use { reader ->
                assertTrue(reader.readOnly)
                assertEquals(child.id, reader.expansions(route.rootId).single().childId)
                assertFailsWith<IllegalStateException> { UnderstandingCore(reader).expand("readOnly", ref) }
            }
        }
    }
}
