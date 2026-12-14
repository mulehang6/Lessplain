package com.lessplain.ui.canvas

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonDeserializer
import com.lessplain.core.UnderstandingCore
import com.lessplain.ide.canvas.PanelPage
import com.lessplain.ide.results.PendingResult
import com.lessplain.ide.results.ResultTargetKind
import com.lessplain.model.*
import com.lessplain.storage.UnderstandingRepository
import com.lessplain.storage.historyRows
import java.nio.file.Path
import kotlin.test.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/** 检查实际反序列化次数，避免在不同机器上用毫秒阈值判断性能。 */
class StorageCostTest {
    @TempDir lateinit var directory: Path
    private val graph = UnderstandingGraph(listOf(GraphNode("n", "校验")), emptyList())
    private var decoded = 0
    private val gson = GsonBuilder().registerTypeAdapter(UnderstandingRecord::class.java,
        JsonDeserializer<UnderstandingRecord> { value, _, _ ->
            decoded++
            Gson().fromJson(value, UnderstandingRecord::class.java)
        }).create()

    @Test fun historyOnlyParsesItsPreviewAndBrowsingReadsNoGraph() {
        UnderstandingRepository(directory, gson).use { repo ->
            val core = UnderstandingCore(repo)
            val records = List(8) { core.present(4, "create-$it", "问题 $it", graph, "root") }
            val id = records.first().id
            val request = UnderstandingPanelRequest(PanelPage.HISTORY, id, id, emptyList(), "")
            decoded = 0
            val page = readUnderstandingPanelData(repo, request)
            assertEquals(records.size, page.history.records.size)
            assertEquals(page.history.records.first().id, page.history.preview?.id)
            assertNull(page.displayed)
            assertEquals(1, decoded)
            decoded = 0
            assertEquals(id, readUnderstandingPanelData(repo, request.copy(search = "问题 0")).history.records.single().id)
            assertEquals(1, repo.historyRows("", 1, 1).size)
            val state = BrowseState(id, "n", zoom = 0.8)
            repo.saveBrowseState(state)
            repo.saveBrowseState(state)
            assertEquals(state, repo.getBrowseState(id))
            assertFailsWith<UnderstandingInputException> { repo.saveBrowseState(BrowseState("missing")) }
            assertNull(repo.getBrowseState("missing"))
            assertEquals(0, decoded)
        }
    }

    @Test fun deepestUnreadAnswerWinsWithoutBuildingTheCanvas() {
        UnderstandingRepository(directory, gson).use { repo ->
            val core = UnderstandingCore(repo)
            val root = core.present(4, "root", "根问题", graph, "root")
            val q = core.prepareQuestion("追问", core.captureContext(root.id, "n").token).question
            val child = core.present(4, "child", q.text, graph, "child", questionId = q.id)
            val next = core.prepareQuestion("细节", core.captureContext(child.id, "n").token).question
            val deep = PendingResult("answer:deep", child.id, next.id, 3)
            val first = PendingResult("record:child", child.id, q.id, 2)
            val unread = listOf(first, deep, PendingResult("root", root.id, null, 1),
                deep.copy(targetKind = ResultTargetKind.TUTORIAL, createdAt = 4))
            decoded = 0
            val roots = setOf(root.id)
            assertEquals(mapOf(root.id to first), historyUnreadResults(repo, roots, listOf(first)))
            assertEquals(mapOf(root.id to deep), historyUnreadResults(repo, roots, unread))
            assertTrue(historyUnreadResults(repo, setOf("other"), unread).isEmpty())
            assertEquals(0, decoded)
        }
    }
}
