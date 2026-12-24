package com.lessplain.ui.canvas

import com.lessplain.core.graph.FollowUpLayer
import com.lessplain.core.graph.GraphHierarchyEntry
import com.lessplain.core.graph.graphHierarchyEntries
import com.lessplain.ide.canvas.PanelPage
import com.lessplain.ide.results.PendingResult
import com.lessplain.model.BrowseState
import com.lessplain.model.UnderstandingRecord
import com.lessplain.storage.UnderstandingRepository
import com.lessplain.storage.search.historyRows
import com.lessplain.storage.search.questionRoots
import com.lessplain.storage.search.recordRoots
import com.lessplain.ui.history.HISTORY_PAGE_SIZE
import com.lessplain.ui.history.HistoryFolderPage
import com.lessplain.ui.history.HistoryPage
import com.lessplain.ui.history.historyFolderPage

/** 在界面线程捕获加载参数，后台读取不接触 Service 的活动选择。 */
internal data class UnderstandingPanelRequest(
    val page: PanelPage,
    val activeRecordId: String?,
    val rootRecordId: String?,
    val layers: List<FollowUpLayer>,
    val search: String,
    val historyPage: Int = 0,
    val filePath: String? = null,
    val folders: Map<String, String> = emptyMap(),
)

internal data class UnderstandingPanelData(
    val selected: UnderstandingRecord?,
    val displayed: UnderstandingRecord?,
    val history: HistoryPage,
    val hierarchyRootId: String?,
    val hierarchy: List<GraphHierarchyEntry>,
    val initialBrowse: BrowseState?,
)

/** 图表页不读取历史列表；全部数据库工作在后台调用本函数。 */
internal fun readUnderstandingPanelData(
    repository: UnderstandingRepository,
    request: UnderstandingPanelRequest,
    pending: List<PendingResult> = emptyList(),
    remember: (UnderstandingRecord) -> Unit = {},
): UnderstandingPanelData {
    val selected = request.activeRecordId?.takeUnless { request.page == PanelPage.HISTORY }?.let { com.lessplain.core.background.cancellationAwareResult { repository.getRecord(it) }.getOrNull() }
    val layer = request.layers.lastOrNull()?.takeUnless { request.page == PanelPage.HISTORY }
    val displayed = if (layer == null) selected else if (layer.recordId == selected?.id) selected
        else repository.getRecord(layer.recordId)
    var folders: HistoryFolderPage? = null
    val rows = when {
        request.page != PanelPage.HISTORY && displayed != null -> emptyList()
        request.search.isBlank() && request.filePath == null -> repository.historyRows("", HISTORY_PAGE_SIZE, 0) { headers ->
            val (page, ids) = historyFolderPage(headers, request.folders, request.historyPage)
            folders = page
            ids
        }
        else -> repository.historyRows(request.search, HISTORY_PAGE_SIZE + 1, request.historyPage * HISTORY_PAGE_SIZE, request.filePath)
    }
    val history = (if (folders == null) rows.take(HISTORY_PAGE_SIZE) else rows).map { it.record }
    val rootId = if (request.page == PanelPage.HISTORY) null else
        request.rootRecordId ?: if (request.layers.isEmpty()) displayed?.id else null
    val hierarchy = if (displayed != null && request.page != PanelPage.HISTORY)
        graphHierarchyEntries(repository, rootId, remember) else emptyList()
    val initialBrowse = if (displayed != null && request.page == PanelPage.CANVAS && layer?.nodeId == null)
        repository.getBrowseState(displayed.id) else null
    val unread = if (request.page == PanelPage.HISTORY) historyUnreadResults(repository, history.map { it.id }.toSet(), pending) else emptyMap()
    val preview = if (request.page == PanelPage.HISTORY && request.historyPage == 0 &&
        request.search.isBlank() && request.filePath == null) history.firstOrNull()?.let { header ->
        com.lessplain.core.background.cancellationAwareResult { repository.getRecord(header.id) }.getOrNull()
            ?.takeIf { it.revision == header.revision }
    } else null
    val historyPage = HistoryPage(history, folders?.hasNext ?: (rows.size > HISTORY_PAGE_SIZE), unread,
        rows.associate { it.record.id to it.summary }, preview, folders ?: HistoryFolderPage())
    return UnderstandingPanelData(selected, displayed, historyPage, rootId, hierarchy, initialBrowse)
}

/** 未读回答归入所属根记录，打开条目仍定位具体回答并逐项清除未读。 */
internal fun historyUnreadResults(
    repository: UnderstandingRepository, roots: Set<String>, pending: List<PendingResult>,
): Map<String, PendingResult> {
    if (pending.isEmpty() || roots.isEmpty()) return emptyMap()
    val records = repository.recordRoots(pending.mapNotNullTo(hashSetOf()) { it.recordId })
    val parents = repository.questionRoots(pending.mapNotNullTo(hashSetOf()) { it.questionId })
    return buildMap {
        for (result in pending) {
            val root = parents[result.questionId] ?: records[result.recordId] ?: result.recordId ?: continue
            if (root in roots && (get(root)?.createdAt ?: Long.MIN_VALUE) < result.createdAt) put(root, result)
        }
    }
}
