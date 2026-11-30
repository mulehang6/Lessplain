package com.lessplain.tutorial.catalog

import com.google.gson.Gson
import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.project.Project
import com.lessplain.tutorial.TutorialProblem
import com.lessplain.tutorial.TutorialRecord
import com.lessplain.tutorial.persistence.newId
import com.lessplain.tutorial.tutorialRequire

/** 目录保存文件夹和教程位置，正文由教程存储持有。 */
internal data class CatalogItem(
    val id: String,
    val parentId: String?,
    val title: String,
    val tutorialId: String? = null,
)

/** 列表顺序就是同级顺序；持久化成功后才替换内存中的目录。 */
internal class TutorialCatalog(private val read: () -> String?, private val write: (String) -> Unit) {
    private val gson = Gson()
    private var items = read()?.let { gson.fromJson(it, Array<CatalogItem>::class.java)?.toList() }.orEmpty().also(::validate)

    constructor(project: Project) : this(
        { PropertiesComponent.getInstance(project).getValue(KEY) },
        { PropertiesComponent.getInstance(project).setValue(KEY, it) },
    )

    fun snapshot(): List<CatalogItem> = items.toList()

    fun unfiled(records: List<TutorialRecord>): List<CatalogItem> {
        val placed = items.mapNotNullTo(hashSetOf()) { it.tutorialId }
        return records.filterNot { it.id in placed }.sortedByDescending { it.createdAt }
            .map { CatalogItem("unfiled:${it.id}", null, it.title, it.id) }
    }

    /** 与目录的文件顺序一致，包括收起的子目录和根层的未归档教程。 */
    fun adjacentFile(records: List<TutorialRecord>, id: String, entryId: String?, delta: Int): CatalogItem? {
        val currentIds = records.mapTo(hashSetOf()) { it.id }
        val children = items.groupBy { it.parentId }
        val ordered = buildList {
            fun append(parent: String?) {
                for (item in children[parent].orEmpty()) {
                    if (item.tutorialId == null) append(item.id)
                    else if (item.tutorialId in currentIds) add(item)
                }
            }
            append(null)
            addAll(unfiled(records))
        }
        val current = ordered.indexOfFirst { it.id == entryId && it.tutorialId == id }
            .takeIf { it >= 0 } ?: ordered.indexOfFirst { it.tutorialId == id }
        if (current < 0) return null
        return if (delta < 0) ordered.subList(0, current).lastOrNull { it.tutorialId != id }
        else ordered.subList(current + 1, ordered.size).firstOrNull { it.tutorialId != id }
    }

    fun folderAt(path: List<String>): CatalogItem? {
        var parent: CatalogItem? = null
        for (name in path) {
            parent = items.firstOrNull { it.tutorialId == null && it.parentId == parent?.id && it.title == name.trim() }
                ?: return null
        }
        return parent
    }

    /** 使用教程在目录中的最近父级，优先从当前入口反查。 */
    fun folderAncestors(tutorialId: String, entryId: String? = null): List<String> {
        val byId = items.associateBy { it.id }
        val entries = items.filter { it.tutorialId == tutorialId }.sortedBy { it.id != entryId }
        return entries.flatMap { entry ->
            generateSequence(entry.parentId) { byId[it]?.parentId }.toList()
        }.distinct()
    }

    fun createFolder(parentId: String?, title: String): CatalogItem {
        val item = CatalogItem(newId("folder"), parentId, title.trim())
        commit(items + item)
        return item
    }

    fun rename(id: String, title: String) {
        val item = item(id)
        tutorialRequire(item.tutorialId == null, "INVALID_KIND", "id", "只能在目录中重命名文件夹")
        commit(items.map { if (it.id == id) it.copy(title = title.trim()) else it })
    }

    fun move(id: String, parentId: String?) {
        item(id)
        commit(items.map { if (it.id == id) it.copy(parentId = parentId) else it })
    }

    fun place(tutorialId: String, title: String, parentId: String?): CatalogItem {
        items.firstOrNull { it.tutorialId == tutorialId && it.parentId == parentId }?.let { return it }
        val item = CatalogItem(newId("entry"), parentId, title, tutorialId)
        commit(items + item)
        return item
    }

    /** 首次生成可建议目录；后续重试保留用户已安排的目录位置。 */
    fun placeNew(tutorialId: String, title: String, path: List<String>) {
        if (path.isEmpty() || items.any { it.tutorialId == tutorialId }) return
        tutorialRequire(path.all { it.isNotBlank() }, "EMPTY_TITLE", "folderPath", "目录名称不能为空")
        var parent: String? = null
        // 整条路径与引用一次提交，避免校验失败留下半条目录。
        val next = items.toMutableList()
        for (name in path) {
            val existing = next.firstOrNull { it.parentId == parent && it.tutorialId == null && it.title == name.trim() }
            val folder = existing ?: CatalogItem(newId("folder"), parent, name.trim()).also(next::add)
            parent = folder.id
        }
        next += CatalogItem(newId("entry"), parent, title, tutorialId)
        commit(next)
    }

    fun canPaste(source: CatalogItem, parentId: String?): Boolean =
        generateSequence(items.firstOrNull { it.id == parentId }) { row ->
            items.firstOrNull { it.id == row.parentId }
        }.none { it.id == source.id }

    fun duplicate(source: CatalogItem, parentId: String?, copyTutorial: (String, String) -> TutorialRecord?) {
        tutorialRequire(canPaste(source, parentId), "DIRECTORY_CYCLE", "parentId", "不能粘贴到自身或子目录")
        val children = items.groupBy { it.parentId }
        val additions = mutableListOf<CatalogItem>()
        val siblingTitles = children[parentId].orEmpty().map { it.title }.toSet()
        val title = if (source.title !in siblingTitles && source.parentId != parentId) source.title
        else generateSequence(1) { it + 1 }.map { index ->
            if (index == 1) "${source.title} 副本" else "${source.title} 副本 $index"
        }.first { it !in siblingTitles }

        fun add(item: CatalogItem, destination: String?, name: String) {
            val tutorialId = item.tutorialId?.let { copyTutorial(it, name)?.id ?: return }
            val copy = CatalogItem(newId(if (tutorialId == null) "folder" else "entry"), destination, name, tutorialId)
            additions += copy
            children[item.id].orEmpty().forEach { add(it, copy.id, it.title) }
        }
        add(source, parentId, title)
        commit(items + additions)
    }

    fun forgetTutorial(tutorialId: String, pruneEmptyFolders: Boolean = false): Set<String> {
        val next = items.filterNot { it.tutorialId == tutorialId }.toMutableList()
        val pruned = linkedSetOf<String>()
        if (pruneEmptyFolders) {
            val candidates = folderAncestors(tutorialId).toMutableSet()
            while (candidates.isNotEmpty()) {
                val empty = candidates.filter { id -> next.none { it.parentId == id } }
                if (empty.isEmpty()) break
                candidates.removeAll(empty.toSet())
                pruned.addAll(empty)
                next.removeAll { it.id in pruned }
            }
        }
        if (next.size != items.size) commit(next)
        return pruned
    }

    private fun item(id: String) = items.firstOrNull { it.id == id }
        ?: throw TutorialProblem("NOT_FOUND", "id", "目录项不存在")

    private fun commit(next: List<CatalogItem>) {
        validate(next)
        write(gson.toJson(next))
        items = next
    }

    private fun validate(values: List<CatalogItem>) {
        tutorialRequire(values.map { it.id }.distinct().size == values.size, "DUPLICATE_ID", "id", "目录项重复")
        val byId = values.associateBy { it.id }
        for (item in values) {
            tutorialRequire(item.id.isNotBlank() && item.title.isNotBlank(), "EMPTY_TITLE", "title", "目录名称不能为空")
            val visited = mutableSetOf(item.id)
            var parent = item.parentId
            while (parent != null) {
                tutorialRequire(visited.add(parent), "DIRECTORY_CYCLE", "parentId", "不能移入自身或子目录")
                val folder = byId[parent]
                tutorialRequire(folder != null && folder.tutorialId == null, "INVALID_PARENT", "parentId", "目标必须是现有目录")
                parent = folder!!.parentId
            }
        }
        val folders = values.filter { it.tutorialId == null }
        tutorialRequire(folders.map { it.parentId to it.title }.distinct().size == folders.size,
            "DUPLICATE_TITLE", "title", "同级目录名称不能重复")
    }

    companion object { private const val KEY = "lessplain.tutorial.catalog" }
}
