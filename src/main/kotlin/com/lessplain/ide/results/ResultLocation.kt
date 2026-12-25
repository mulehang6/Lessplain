package com.lessplain.ide.results

import com.lessplain.core.background.cancellationAwareResult
import com.lessplain.core.graph.FollowUpLayer
import com.lessplain.core.graph.graphHierarchyEntries
import com.lessplain.model.UnderstandingRecord
import com.lessplain.storage.UnderstandingRepository

/** 结果展示所需的关系和完整层级在后台解析，界面一次性应用。 */
internal data class ResultLocation(
    val record: UnderstandingRecord,
    val rootRecordId: String? = null,
    val layers: List<FollowUpLayer> = emptyList(),
    val questionId: String? = null,
    val nodeId: String? = null,
)

internal fun loadResultLocation(repository: UnderstandingRepository, result: PendingResult): ResultLocation? {
    val question = result.questionId?.let { cancellationAwareResult { repository.getQuestion(it) }.getOrNull() }
    val context = question?.let { cancellationAwareResult { repository.getContext(it.contextToken) }.getOrNull() }
    val ownerId = question?.ownerRecordId ?: context?.recordId
    val nodeId = context?.nodeId
    val savedGraphId = question?.resolution?.recordId
    if (savedGraphId != null && result.recordId == savedGraphId) {
        val record = repository.getRecord(savedGraphId)
        val focusNode = nodeId?.takeIf { ownerId == record.id && record.graph.nodes.any { node -> node.id == it } }
        return recordLocation(repository, record).copy(nodeId = focusNode)
    }
    if (ownerId != null && nodeId != null) {
        val owner = repository.getRecord(ownerId)
        var root = owner
        val visited = mutableSetOf<String>()
        while (root.parentId != null && visited.add(root.id)) root = repository.getRecord(requireNotNull(root.parentId))
        val layer = FollowUpLayer(owner.id, nodeId)
        val entry = graphHierarchyEntries(repository, root.id).firstOrNull { it.layers.lastOrNull() == layer }
        return ResultLocation(owner, root.id, entry?.layers ?: listOf(layer), question.id)
    }
    return result.recordId?.let { recordLocation(repository, repository.getRecord(it)) }
}

/** 由历史、原生 Diff 或通知直达下层时仍保留返回路径。 */
internal fun recordLocation(repository: UnderstandingRepository, record: UnderstandingRecord): ResultLocation {
    if (record.expandFrom == null) return ResultLocation(record)
    var root = record
    val seen = hashSetOf<String>()
    while (root.parentId != null && seen.add(root.id)) root = repository.getRecord(requireNotNull(root.parentId))
    val path = graphHierarchyEntries(repository, root.id).single {
        it.layers.lastOrNull() == FollowUpLayer(record.id, null, record.expandFrom)
    }
    return ResultLocation(record, root.id, path.layers)
}
