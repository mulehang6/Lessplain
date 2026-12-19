package com.lessplain.diagram.lesson

import com.lessplain.storage.TutorialReferenceKind
import com.lessplain.storage.TutorialReferenceTarget
import com.lessplain.tutorial.catalog.CatalogItem
import com.lessplain.tutorial.catalog.TutorialOutlineEntry

internal data class ReadingPoint(val file: String, val step: String)

internal data class OutlineRow(
    val key: String,
    val title: String,
    val depth: Int,
    val kind: TutorialReferenceKind,
    val parents: List<String>,
    val point: ReadingPoint? = null,
    val number: Int = 0,
    val pageDelta: Int = 0,
    val readable: Boolean = true,
)

/** 只沿节点实际引用的目录、文件与讲解点投影。文件别名保留目录身份，步骤按稳定 ID 去重。 */
internal fun linkedRows(
    items: List<CatalogItem>,
    targets: Collection<TutorialReferenceTarget>,
    outline: (String) -> List<TutorialOutlineEntry>,
): List<OutlineRow> {
    val folders = targets.filter { it.kind == TutorialReferenceKind.FOLDER }.mapTo(hashSetOf()) { it.id }
    val files = targets.filter { it.kind == TutorialReferenceKind.FILE }.mapTo(hashSetOf()) { it.id }
    val steps = targets.filter { it.kind == TutorialReferenceKind.STEP }.groupBy({ it.id }, { it.stepId })
    val children = items.groupBy { it.parentId }
    val seen = hashSetOf<String>()
    fun collect(path: List<String>): List<OutlineRow> = buildList {
        for (item in children[path.lastOrNull()].orEmpty()) {
            val id = item.tutorialId
            val parents = path + item.id
            if (id == null) {
                val rows = collect(parents)
                if (rows.isNotEmpty()) {
                    add(OutlineRow(item.id, item.title, path.size, TutorialReferenceKind.FOLDER, path))
                    addAll(rows)
                }
                continue
            }
            val whole = id in files || path.any(folders::contains)
            if (!whole && id !in steps) continue
            // 同一文件存在多个目录入口时，文件级引用只需一个入口。
            if (id in seen && path.none(folders::contains)) continue
            val entries = outline(id)
            val selected = if (whole) null else steps[id].orEmpty().toMutableSet()
            val byId = entries.associateBy { it.id }
            selected?.toList()?.forEach { key ->
                var parent = byId[key]?.parent
                while (parent != null && selected.add(parent)) parent = byId[parent]?.parent
            }
            val grouped = entries.groupBy { it.parent }
            val leaves = mutableListOf<OutlineRow>()
            fun append(parent: String?, depth: Int) {
                grouped[parent].orEmpty().forEachIndexed { index, entry ->
                    if (selected != null && entry.id !in selected) return@forEachIndexed
                    leaves += OutlineRow("${item.id}/${entry.id}", entry.label, depth, TutorialReferenceKind.STEP,
                        parents, ReadingPoint(id, entry.id), index + 1, readable = entry.readable)
                    append(entry.id, depth + 1)
                }
            }
            append(null, parents.size)
            if (leaves.isEmpty()) continue
            seen += id
            add(OutlineRow(item.id, item.title, path.size, TutorialReferenceKind.FILE, path))
            addAll(leaves)
        }
    }
    return collect(emptyList())
}

/** 长目录按页展开。跨页时补齐第一行的祖先，避免孤立的步骤列表。 */
internal class LinkedOutline(val rows: List<OutlineRow>, initial: ReadingPoint?) {
    val route = rows.filter { it.readable }.mapNotNull { it.point }.distinct()
    var selected = initial?.takeIf(route::contains)
        private set
    val closed = mutableSetOf<String>()
    private var offset = 0
    var visible: List<OutlineRow> = emptyList()
        private set

    init {
        val first = rows.firstOrNull { it.point != null && (selected == null || it.point == selected) }
        rows.filter { it.kind == TutorialReferenceKind.FILE && it.key !in first?.parents.orEmpty() }
            .mapTo(closed) { it.key }
        update(first)
    }

    fun select(point: ReadingPoint) {
        val row = rows.firstOrNull { it.point == point } ?: return
        selected = point
        closed.removeAll(row.parents.toSet())
        update(row)
    }

    fun toggle(row: OutlineRow) {
        if (row.pageDelta != 0) offset += row.pageDelta * PAGE
        else if (!closed.add(row.key)) closed.remove(row.key)
        update(row.takeIf { it.pageDelta == 0 })
    }

    private fun update(focus: OutlineRow?) {
        val all = rows.filter { row -> row.parents.none(closed::contains) }
        if (all.isEmpty()) { visible = emptyList(); return }
        offset = offset.coerceIn(0, all.lastIndex / PAGE * PAGE)
        val index = all.indexOf(focus)
        if (index >= 0 && index !in offset until offset + PAGE) offset = index / PAGE * PAGE
        visible = buildList {
            if (offset > 0) {
                add(pageRow("上一页", -1))
                val ancestors = all[offset].parents
                addAll(all.take(offset).filter { it.key in ancestors }.takeLast(3))
            }
            addAll(all.drop(offset).take(PAGE))
            if (offset + PAGE < all.size) add(pageRow("下一页", 1))
        }
    }

    private fun pageRow(title: String, delta: Int) =
        OutlineRow("page-$delta", title, 0, TutorialReferenceKind.FOLDER, emptyList(), pageDelta = delta)

    private companion object { const val PAGE = 8 }
}
