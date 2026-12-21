package com.lessplain.ui.history

import com.lessplain.core.UnderstandingCore
import com.lessplain.ide.canvas.HistoryFolderSettings
import com.lessplain.ide.canvas.PanelPage
import com.lessplain.mcp.GraphMcpFixture
import com.lessplain.model.GraphNode
import com.lessplain.model.UnderstandingGraph
import com.lessplain.storage.RecordHeader
import com.lessplain.storage.UnderstandingRepository
import com.lessplain.ui.canvas.UnderstandingPanelRequest
import com.lessplain.ui.canvas.readUnderstandingPanelData
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.awt.event.ActionEvent
import java.nio.file.Path
import kotlin.test.*

class HistoryFoldersTest {
    private val titles = listOf("入门 10 · 结束", "普通图", "入门 01a · 细节", "入门 2 · 第二章", "入门 01 · 开始")
    private val records = titles.mapIndexed { i, title -> RecordHeader("r$i", title, 1, null) }

    @Test fun `series occupies one page slot and chapter suffix follows its number`() {
        val (first, ids) = historyFolderPage(records, emptyMap(), 0, size = 1)
        assertTrue(first.hasNext)
        assertEquals(listOf("r0", "r2", "r3", "r4"), ids)
        val (last, lastIds) = historyFolderPage(records, emptyMap(), 1, size = 1)
        assertFalse(last.hasNext)
        assertEquals(listOf("r1"), lastIds)
        val items = records.map { RecordListItem(it.id, it.title, it.id, pendingCount = 1, hasUnread = it.id == "r0") }
        val rows = folderRows(items, first.members, emptySet())
        assertEquals(listOf(null, "r4", "r2", "r3", "r0", "r1"), rows.map { it.recordId })
        assertEquals("01 · 开始", rows[1].label)
        assertEquals(titles.last(), rows[1].title)
        val collapsed = folderRows(items, first.members, setOf("入门"))
        assertEquals(2, collapsed.size)
        assertTrue(collapsed.first().hasUnread)
        assertEquals(4, collapsed.first().pendingCount)
    }

    @Test fun `manual folders persist without changing graph title and user can opt out`() {
        GraphMcpFixture("LessplainFolders").use { fixture ->
            fixture.onEdt {
                val service = fixture.graphs
                val settings = service.historyFolders
                settings.assign(setOf("r1", "r2"), "关注")
                settings.assign(setOf("r0"), "")
                val saved = HistoryFolderSettings(service.project)
                assertEquals(settings.entries, saved.entries)
                val (page, _) = historyFolderPage(records, saved.entries, 0)
                assertNull(page.members["r0"])
                assertEquals("关注", page.members["r1"])
                assertEquals("关注", page.members["r2"])
                val chosen = mutableListOf<String>()
                val panel = RecordListPanel(service) { chosen.add(it.title) }
                try {
                    panel.records(records, page = page)
                    val list = panel.list
                    fun press(key: String) = list.actionMap.get(key).actionPerformed(ActionEvent(list, 0, key))
                    list.selectedIndex = 1
                    assertEquals("关注", list.selectedValue.folder)
                    val size = list.model.size
                    press("open")
                    assertTrue(chosen.isEmpty())
                    assertEquals(size - 2, list.model.size)
                    press("folder-RIGHT")
                    assertEquals(size, list.model.size)
                    list.selectedIndex = 2
                    press("open")
                    assertEquals(listOf("普通图"), chosen)
                    press("folder-LEFT")
                    assertEquals(1, list.selectedIndex)
                } finally { panel.close() }
                settings.assign(setOf("r1", "r2", "r0"), null)
                assertTrue(HistoryFolderSettings(service.project).entries.isEmpty())
            }
        }
    }

    @Test fun `folder page reads all members but search shows matching graphs directly`(@TempDir root: Path) {
        UnderstandingRepository(root).use { repository ->
            val core = UnderstandingCore(repository)
            val graph = UnderstandingGraph(listOf(GraphNode("n", "阅读")), emptyList())
            titles.forEachIndexed { index, title -> core.present(4, "create-$index", title, graph, "root") }
            val request = UnderstandingPanelRequest(PanelPage.HISTORY, null, null, emptyList(), "")
            val history = readUnderstandingPanelData(repository, request).history
            assertEquals(4, history.folders.members.size)
            assertEquals(5, history.records.size)
            val filtered = readUnderstandingPanelData(repository, request.copy(search = "细节")).history
            assertEquals(titles[2], filtered.records.single().title)
            assertTrue(filtered.folders.members.isEmpty())
        }
    }
}
