package com.lessplain.ui.history

import com.lessplain.ide.results.PendingResult
import com.lessplain.model.UnderstandingRecord
import com.lessplain.storage.RecordHeader
import com.lessplain.storage.search.UnderstandingHistorySummary

internal const val HISTORY_PAGE_SIZE = 100

/** 图历史和引用选择器只交换列表页数据。 */
internal data class HistoryPage(
    val records: List<RecordHeader>,
    val hasNext: Boolean = false,
    val unread: Map<String, PendingResult> = emptyMap(),
    val summaries: Map<String, UnderstandingHistorySummary> = emptyMap(),
    val preview: UnderstandingRecord? = null,
    val folders: HistoryFolderPage = HistoryFolderPage(),
)
