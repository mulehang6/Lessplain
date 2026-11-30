package com.lessplain.ide.results

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.project.Project

internal enum class ResultTargetKind { GRAPH, TUTORIAL }

/** 项目内的结果目标跨 IDE 重启保留，不依赖插件显示名。 */
internal data class PendingResult(
    val key: String,
    val recordId: String?,
    val questionId: String?,
    val createdAt: Long,
    val notified: Boolean = false,
    val isUpdate: Boolean = false,
    val targetKind: ResultTargetKind? = ResultTargetKind.GRAPH,
    val tutorialId: String? = null,
    val annotationId: String? = null,
    val stepId: String? = null,
    val unreadStepIds: Set<String>? = null,
    val unreadFile: Boolean = false,
) {
    fun unreadTutorialRows(): Set<String?> = when {
        annotationId != null -> setOf("answer:$annotationId")
        unreadStepIds != null -> if (unreadFile) unreadStepIds + setOf(null) else unreadStepIds
        else -> setOf(stepId)
    }
}

internal fun resultNotificationTitle(results: List<PendingResult>): String = when {
    results.all { it.key.startsWith("answer:") || it.annotationId != null } -> "问题已答复"
    results.all { it.targetKind == ResultTargetKind.TUTORIAL && !it.isUpdate } -> "教程已创建"
    results.all { it.targetKind == ResultTargetKind.TUTORIAL && it.isUpdate } -> "教程已更新"
    results.any { it.targetKind == ResultTargetKind.TUTORIAL } -> "Lessplain 有新结果"
    results.all { it.isUpdate } -> "理解图已更新"
    results.none { it.isUpdate } -> "新增理解图"
    else -> "理解图有新增和更新"
}

private data class InboxState(
    val pending: List<PendingResult> = emptyList(),
    val seenKeys: Set<String> = emptySet(),
)

internal class ResultInbox(
    private val read: () -> String?,
    private val write: (String) -> Unit,
) {
    constructor(project: Project) : this(
        read = { PropertiesComponent.getInstance(project).getValue(PROPERTY_KEY) },
        write = { PropertiesComponent.getInstance(project).setValue(PROPERTY_KEY, it) },
    )

    private val gson = Gson()
    private val stateType = object : TypeToken<InboxState>() {}.type

    private fun state(): InboxState = runCatching {
        gson.fromJson<InboxState>(read(), stateType)?.let { stored ->
            stored.copy(pending = stored.pending.map { if (it.targetKind == null) it.copy(targetKind = ResultTargetKind.GRAPH) else it })
        } ?: InboxState()
    }.getOrDefault(InboxState())

    @Synchronized
    fun pending(): List<PendingResult> = state().pending

    @Synchronized
    fun register(result: PendingResult): Boolean {
        val current = state()
        if (result.key in current.seenKeys) return false
        write(gson.toJson(current.copy(pending = current.pending + result,
            seenKeys = current.seenKeys + result.key)))
        return true
    }

    @Synchronized
    fun markNotified(keys: Set<String>) {
        val current = state()
        if (current.pending.none { it.key in keys && !it.notified }) return
        write(gson.toJson(current.copy(pending = current.pending.map {
            if (it.key in keys) it.copy(notified = true) else it
        })))
    }

    @Synchronized
    fun markViewed(key: String) {
        val current = state()
        if (current.pending.none { it.key == key }) return
        write(gson.toJson(current.copy(pending = current.pending.filterNot { it.key == key })))
    }

    @Synchronized
    fun markTutorialViewed(tutorialId: String, annotationId: String? = null, stepId: String? = null): Boolean =
        removeTutorialRows(tutorialId, setOf(annotationId?.let { "answer:$it" } ?: stepId))

    @Synchronized
    fun removeTutorialSteps(tutorialId: String, stepIds: Set<String>): Boolean =
        removeTutorialRows(tutorialId, stepIds)

    private fun removeTutorialRows(tutorialId: String, rows: Set<String?>): Boolean {
        val current = state()
        val pending = current.pending.mapNotNull { item ->
            if (item.tutorialId != tutorialId || item.unreadTutorialRows().none(rows::contains)) return@mapNotNull item
            val remaining = item.unreadTutorialRows() - rows
            if (remaining.isEmpty()) null
            else item.copy(unreadStepIds = remaining.filterNotNull().toSet(), unreadFile = null in remaining)
        }
        if (pending == current.pending) return false
        write(gson.toJson(current.copy(pending = pending)))
        return true
    }

    @Synchronized
    fun removeTutorialResults(tutorialId: String, annotationIds: Set<String>? = null): Boolean =
        removeMatching { it.tutorialId == tutorialId && (annotationIds == null || it.annotationId in annotationIds) }

    @Synchronized
    fun removeDeleted(recordIds: Set<String>, questionIds: Set<String>) {
        removeMatching { it.recordId in recordIds || it.questionId in questionIds }
    }

    private fun removeMatching(matches: (PendingResult) -> Boolean): Boolean {
        val current = state()
        val remaining = current.pending.filterNot(matches)
        if (remaining.size == current.pending.size) return false
        write(gson.toJson(current.copy(pending = remaining)))
        return true
    }

    private companion object {
        const val PROPERTY_KEY = "code.comprehension.results.v1"
    }
}
