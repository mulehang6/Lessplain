package com.lessplain.core.graph

import com.lessplain.model.UnderstandingRecord
import com.lessplain.storage.UnderstandingRepository

internal data class GraphHierarchyEntry(
    val title: String,
    val depth: Int,
    val layers: List<FollowUpLayer>,
)

/** 列出全部可达追问层，包括当前深度之下的分支。 */
internal fun graphHierarchyEntries(
    repository: UnderstandingRepository,
    rootRecordId: String?,
): List<GraphHierarchyEntry> {
    val root = rootRecordId?.let { com.lessplain.core.cancellationAwareResult { repository.getRecord(it) }.getOrNull() }
        ?: return emptyList()
    val entries = mutableListOf(GraphHierarchyEntry(root.displayTitle ?: root.question, 0, emptyList()))

    fun visit(record: UnderstandingRecord, path: List<FollowUpLayer>, ancestors: Set<String>) {
        val answersByNode = repository.questionsForRecord(record.id).mapNotNull { question ->
            val child = repository.recordForQuestion(question.id) ?: return@mapNotNull null
            val nodeId = com.lessplain.core.cancellationAwareResult {
                repository.getContext(question.contextToken).nodeId
            }.getOrNull() ?: return@mapNotNull null
            nodeId to child
        }.groupBy({ it.first }, { it.second })
        record.graph.nodes.forEach { node ->
            val answers = answersByNode[node.id].orEmpty()
            if (answers.isEmpty()) return@forEach
            val childPath = path + FollowUpLayer(record.id, node.id)
            entries += GraphHierarchyEntry("${node.label.replace('\n', ' ')} 的追问", childPath.size, childPath)
            answers.forEach { child ->
                if (child.id !in ancestors) {
                    visit(child, childPath, ancestors + child.id)
                }
            }
        }
    }

    visit(root, emptyList(), setOf(root.id))
    return entries
}
