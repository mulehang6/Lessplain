package com.lessplain.core.graph

import com.lessplain.model.UnderstandingRecord
import com.lessplain.storage.UnderstandingRepository
import com.lessplain.storage.questionLinks
import com.lessplain.storage.records.currentRecords
import com.lessplain.storage.records.expansions

internal data class GraphHierarchyEntry(
    val title: String,
    val depth: Int,
    val layers: List<FollowUpLayer>,
)

/** 普通子图单独进入，同一节点的多个追问仍共用一张画布。 */
internal fun graphHierarchyEntries(
    repository: UnderstandingRepository,
    rootRecordId: String?,
    remember: (UnderstandingRecord) -> Unit = {},
): List<GraphHierarchyEntry> {
    val rootId = rootRecordId ?: return emptyList()
    val links = repository.questionLinks(rootId).groupBy { it.parentId }
    val children = repository.expansions(rootId, recursive = true)
    val byParent = children.groupBy { it.origin.recordId }
    val parents = repository.currentRecords(links.keys + rootId + byParent.keys + children.map { it.childId })
    val root = parents[rootId] ?: return emptyList()
    parents.values.forEach(remember)
    val entries = mutableListOf(GraphHierarchyEntry(root.displayTitle ?: root.question, 0, emptyList()))

    // 同一节点的多份回答共用入口，仍按图中节点顺序和回答时间展开。
    val visited = hashSetOf<String>()
    fun visit(record: UnderstandingRecord, path: List<FollowUpLayer>) {
        if (!visited.add(record.id)) return
        for (link in byParent[record.id].orEmpty()) {
            val child = parents[link.childId] ?: continue
            if (child.parentId != record.id || child.expandFrom != link.origin) continue
            val nested = path + FollowUpLayer(child.id, null, link.origin)
            entries += GraphHierarchyEntry(child.displayTitle ?: child.question, nested.size, nested)
            visit(child, nested)
        }
        val answersByNode = links[record.id]?.groupBy { it.nodeId } ?: return
        for (node in record.graph.nodes) {
            val answers = answersByNode[node.id] ?: continue
            val childPath = path + FollowUpLayer(record.id, node.id)
            entries += GraphHierarchyEntry("${node.label.replace('\n', ' ')} 的追问", childPath.size, childPath)
            for (answer in answers) parents[answer.childId]?.let { visit(it, childPath) }
        }
    }
    visit(root, emptyList())
    return entries
}
