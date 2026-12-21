package com.lessplain.ui.history

import com.lessplain.storage.RecordHeader

/** 按系列标题识别已有分章。手动分组优先，空字符串表示显式移出文件夹。 */
private val chapter = Regex("""^(.+?)\s+(\d{1,8})([a-zA-Z]?)\s*·\s*(.+)$""")

internal data class HistoryFolderPage(
    val members: Map<String, String> = emptyMap(),
    val names: Set<String> = emptySet(),
    val hasNext: Boolean = false,
)

/** 先按最新成员决定文件夹在历史中的位置，再分页，避免同一系列散落在不同页。 */
internal fun historyFolderPage(
    records: List<RecordHeader>,
    assignments: Map<String, String>,
    page: Int,
    size: Int = HISTORY_PAGE_SIZE,
): Pair<HistoryFolderPage, List<String>> {
    val series = records.mapNotNull { row ->
        chapter.matchEntire(row.title)?.let { row.id to it.groupValues[1] }
    }.toMap()
    val counts = series.values.groupingBy { it }.eachCount()
    val groups = linkedMapOf<String, MutableList<String>>()
    val folders = mutableMapOf<String, String>()
    for (row in records) {
        val name = assignments[row.id] ?: series[row.id]?.takeIf { counts.getValue(it) > 1 }
        if (!name.isNullOrBlank()) folders[row.id] = name
        val key = folders[row.id]?.let { "folder:$it" } ?: "record:${row.id}"
        groups.getOrPut(key) { mutableListOf() }.add(row.id)
    }
    val offset = page * size
    val ids = groups.values.drop(offset).take(size).flatten()
    val members = ids.mapNotNull { id -> folders[id]?.let { id to it } }.toMap()
    return HistoryFolderPage(members, folders.values.toSortedSet(), groups.size > offset + size) to ids
}

/** 子项保留完整原题用于提示、删除和搜索，列表里只省略与文件夹同名的前缀。 */
internal fun folderRows(
    records: List<RecordListItem>, members: Map<String, String>, collapsed: Set<String>,
): List<RecordListItem> = buildList {
    val grouped = records.groupBy { members[it.recordId] }
    val seen = hashSetOf<String>()
    for (row in records) {
        val name = members[row.recordId]
        if (name == null) {
            add(row)
            continue
        }
        if (!seen.add(name)) continue
        val children = grouped.getValue(name)
        add(RecordListItem("folder:$name", name, null, folder = name, childCount = children.size,
            hasUnread = children.any { it.hasUnread },
            pendingCount = children.sumOf { it.pendingCount }))
        if (name in collapsed) continue
        children.map { child ->
            val match = chapter.matchEntire(child.title)?.takeIf { it.groupValues[1] == name }
            child to match
        }.sortedWith(compareBy({ it.second?.groupValues?.get(2)?.toInt() ?: Int.MAX_VALUE },
            { it.second?.groupValues?.get(3)?.lowercase() })).forEach { (child, match) ->
            add(child.copy(folder = name, label = if (match == null) child.title else child.title.removePrefix(name).trimStart()))
        }
    }
}
