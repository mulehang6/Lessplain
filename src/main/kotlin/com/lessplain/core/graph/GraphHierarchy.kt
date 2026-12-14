package com.lessplain.core.graph

import com.lessplain.model.UnderstandingRecord
import com.lessplain.storage.UnderstandingRepository
import com.lessplain.storage.currentRecords
import com.lessplain.storage.questionLinks

internal data class GraphHierarchyEntry(
    val title: String,
    val depth: Int,
    val layers: List<FollowUpLayer>,
)

/** 列出全部可达追问层，包括当前深度之下的分支。 */
internal fun graphHierarchyEntries(
    repository: UnderstandingRepository,
    rootRecordId: String?,
    remember: (UnderstandingRecord) -> Unit = {},
): List<GraphHierarchyEntry> {
    val rootId = rootRecordId ?: return emptyList()
    val links = repository.questionLinks(rootId).groupBy { it.parentId }
    val parents = repository.currentRecords(links.keys + rootId)
    val root = parents[rootId] ?: return emptyList()
    parents.values.forEach(remember)
    val entries = mutableListOf(GraphHierarchyEntry(root.displayTitle ?: root.question, 0, emptyList()))

    // 同一节点的多份回答共用入口，仍按图中节点顺序和回答时间展开。
    val visited = hashSetOf<String>()
    fun visit(record: UnderstandingRecord, path: List<FollowUpLayer>) {
        if (!visited.add(record.id)) return
        val children = links[record.id]?.groupBy { it.nodeId } ?: return
        for (node in record.graph.nodes) {
            val answers = children[node.id] ?: continue
            val childPath = path + FollowUpLayer(record.id, node.id)
            entries += GraphHierarchyEntry("${node.label.replace('\n', ' ')} 的追问", childPath.size, childPath)
            for (answer in answers) parents[answer.childId]?.let { visit(it, childPath) }
        }
    }
    visit(root, emptyList())
    return entries
}
