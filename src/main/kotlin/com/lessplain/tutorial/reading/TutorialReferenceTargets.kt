package com.lessplain.tutorial.reading

import com.lessplain.storage.TutorialReferenceKind
import com.lessplain.storage.TutorialReferenceTarget
import com.lessplain.tutorial.TutorialService
import com.lessplain.tutorial.catalog.tutorialOutline

/** 按当前目录和正文解释引用目标。 */
internal fun TutorialService.referenceTitle(target: TutorialReferenceTarget): String? {
    val items = catalog.snapshot()
    val folders = items.filter { it.tutorialId == null }.associateBy { it.id }
    fun folderPath(id: String?): List<String> =
        generateSequence(id?.let(folders::get)) { it.parentId?.let(folders::get) }.toList().asReversed().map { it.title }

    if (target.kind == TutorialReferenceKind.FOLDER) {
        if (target.id !in folders) return null
        return folderPath(target.id).joinToString(" / ")
    }
    val record = try { store.record(target.id) } catch (failure: com.lessplain.tutorial.TutorialProblem) {
        if (failure.code == "NOT_FOUND" || failure.code == "DELETED") return null
        throw failure
    }
    val path = folderPath(items.firstOrNull { it.tutorialId == record.id }?.parentId) + record.title
    if (target.kind == TutorialReferenceKind.FILE) return path.joinToString(" / ")
    val point = tutorialOutline(record.markdown, store.annotations(record.id)).firstOrNull { it.id == target.stepId } ?: return null
    return (path + point.label).joinToString(" / ")
}
