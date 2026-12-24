package com.lessplain.ide.results

import com.lessplain.core.background.cancellationAwareResult
import com.lessplain.core.graph.FollowUpLayer
import com.lessplain.core.graph.graphHierarchyEntries
import com.lessplain.model.UnderstandingRecord
import com.lessplain.model.UnderstandingQuestion
import com.lessplain.storage.UnderstandingRepository

/** 结果展示所需的关系和完整层级在后台解析，界面一次性应用。 */
internal data class ResultLocation(
    val record: UnderstandingRecord,
    val rootRecordId: String? = null,
    val layers: List<FollowUpLayer> = emptyList(),
    val questionId: String? = null,
    val nodeId: String? = null,
    val answer: GraphAnswerResult? = null,
)

internal data class GraphAnswerResult(val question: String, val answer: String)

internal fun loadResultLocation(repository: UnderstandingRepository, result: PendingResult, openAnswer: Boolean = false): ResultLocation? {
    val question = result.questionId?.let { cancellationAwareResult { repository.getQuestion(it) }.getOrNull() }
    val context = question?.let { cancellationAwareResult { repository.getContext(it.contextToken) }.getOrNull() }
    val ownerId = question?.ownerRecordId ?: context?.recordId
    val nodeId = context?.nodeId
    if (ownerId != null && context?.edgeSource != null && result.key.startsWith("answer:")) {
        val owner = recordLocation(repository, repository.getRecord(ownerId))
        return owner.copy(answer = if (openAnswer) loadAnswer(repository, question, result.key) else null)
    }
    if (ownerId != null && nodeId != null) {
        val owner = repository.getRecord(ownerId)
        var root = owner
        val visited = mutableSetOf<String>()
        while (root.parentId != null && visited.add(root.id)) root = repository.getRecord(requireNotNull(root.parentId))
        if (result.key.startsWith("answer:")) {
            val parent = owner.parentId?.let { parentId ->
                val parentQuestion = owner.questionId?.let(repository::getQuestion)
                parentQuestion?.let { repository.getContext(it.contextToken).nodeId }?.let { FollowUpLayer(parentId, it) }
            }
            val path = if (owner.expandFrom != null) recordLocation(repository, owner).layers else parent?.let { layer -> graphHierarchyEntries(repository, root.id).firstOrNull { it.layers.lastOrNull() == layer }?.layers }
                .orEmpty()
            val answer = if (openAnswer) loadAnswer(repository, question, result.key) else null
            return ResultLocation(owner, root.id, path, nodeId = nodeId, answer = answer)
        }
        val layer = FollowUpLayer(owner.id, nodeId)
        val entry = graphHierarchyEntries(repository, root.id).firstOrNull { it.layers.lastOrNull() == layer }
        return ResultLocation(owner, root.id, entry?.layers ?: listOf(layer), question.id)
    }
    return result.recordId?.let { recordLocation(repository, repository.getRecord(it)) }
}

private fun loadAnswer(
    repository: UnderstandingRepository, question: UnderstandingQuestion, key: String,
): GraphAnswerResult? = repository.answersForQuestion(question.id)
    .let { answers -> answers.firstOrNull { "answer:${it.id}" == key } ?: answers.lastOrNull() }
    ?.let { GraphAnswerResult(question.text, it.answer) }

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
