package com.lessplain.storage.search

import com.lessplain.model.*
import com.lessplain.model.graph.sourceAnchor
import com.lessplain.storage.UnderstandingRepository
import com.lessplain.storage.records.readUnderstandingRecord
import java.sql.Connection

/** 在写事务内复核原材料和精确片段，防止仅凭同名或旧行号声称复用。 */
internal fun UnderstandingRepository.validateCitations(
    db: Connection,
    graph: UnderstandingGraph,
    previous: UnderstandingGraph? = null,
) {
    val versions = mutableMapOf<Pair<String, Int>, UnderstandingRecord>()
    for (node in graph.nodes) {
        val ref = node.citation ?: continue
        val target = graph.sourceAnchor(node) ?: throw UnderstandingInputException("引用节点缺少源码")
        val old = previous?.nodes?.firstOrNull { it.id == node.id && it.citation == ref }
        if (old != null && previous.sourceAnchor(old) == target) continue
        val origin = versions.getOrPut(ref.recordId to ref.revision) {
            db.prepareStatement("SELECT data FROM record_versions WHERE record_id=? AND revision=?").use { query ->
                query.setString(1, ref.recordId)
                query.setInt(2, ref.revision)
                query.executeQuery().use { rows ->
                    requireInput(rows.next(), "引用的图版本不存在")
                    gson.readUnderstandingRecord(rows.getString(1))
                }
            }
        }
        val original = origin.graph.nodes.singleOrNull { it.id == ref.nodeId }
            ?: throw UnderstandingInputException("引用的节点不存在")
        requireInput(origin.graph.sourceAnchor(original)?.sameExcerpt(target) == true,
            "复用节点必须保留原版本、上下文和关注片段，请重新核验")
    }
}
