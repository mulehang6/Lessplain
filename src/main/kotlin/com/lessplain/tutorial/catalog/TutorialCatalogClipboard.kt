package com.lessplain.tutorial.catalog

import com.lessplain.tutorial.TutorialProblem
import com.lessplain.tutorial.TutorialService

/** 教程目录内共享的剪贴板。剪切移动原条目，复制粘贴产生独立正文。 */
internal class TutorialCatalogClipboard(private val service: TutorialService) {
    private data class Selection(val item: CatalogItem, val cut: Boolean)
    private var selection: Selection? = null

    fun put(item: CatalogItem, cut: Boolean) { selection = Selection(item, cut) }

    fun canPaste(parentId: String?): Boolean = !service.store.readOnly &&
        currentItem()?.let { service.catalog.canPaste(it, parentId) } == true

    fun paste(parentId: String?) {
        val clipboard = selection ?: return
        val item = currentItem() ?: return
        if (!canPaste(parentId)) return
        if (!clipboard.cut) service.catalog.duplicate(item, parentId) { id, title ->
            try { service.store.duplicate(id, title) } catch (failure: TutorialProblem) {
                if (failure.code == "NOT_FOUND" || failure.code == "DELETED") null else throw failure
            }
        } else {
            if (item.id.startsWith("unfiled:")) service.catalog.place(requireNotNull(item.tutorialId), item.title, parentId)
            else service.catalog.move(item.id, parentId)
            selection = null
        }
        service.changed("catalog")
    }

    private fun currentItem(): CatalogItem? {
        val item = selection?.item ?: return null
        val live = if (item.id.startsWith("unfiled:")) item
        else service.catalog.snapshot().firstOrNull { it.id == item.id } ?: return null
        val tutorialId = live.tutorialId
        return live.takeIf { tutorialId == null || service.store.list().any { record -> record.id == tutorialId } }
    }
}
