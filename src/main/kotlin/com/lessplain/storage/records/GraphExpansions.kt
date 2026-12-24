package com.lessplain.storage.records

import com.lessplain.model.ExpansionRef
import com.lessplain.model.UnderstandingGraph
import com.lessplain.model.UnderstandingRecord
import com.lessplain.model.graph.GraphCluster
import com.lessplain.model.requireInput
import com.lessplain.model.validate
import com.lessplain.storage.UnderstandingRepository
import java.sql.Connection

internal data class ExpansionLink(val origin: ExpansionRef, val childId: String)

internal class ExistingExpansion(val childId: String) : IllegalArgumentException("该入口已有子图：$childId")

/** 只读首版的入口。revision 表示当时的父图版本，后续改标题不会改变入口身份。 */
internal fun UnderstandingRepository.expansions(parent: String, recursive: Boolean = false): List<ExpansionLink> =
    connect().use { db ->
        val scope = if (recursive) """WITH RECURSIVE family(id) AS (
            SELECT ? UNION SELECT r.id FROM records r JOIN family f ON r.parent_id=f.id
        ) SELECT id FROM family""" else "SELECT ?"
        db.prepareStatement("""SELECT json_extract(data,'$.expandFrom'), record_id FROM record_versions
            WHERE revision=1 AND json_extract(data,'$.expandFrom') IS NOT NULL
            AND json_extract(data,'$.parentId') IN ($scope) ORDER BY rowid""").use { statement ->
            statement.setString(1, parent)
            statement.executeQuery().use { rows -> buildList {
                while (rows.next()) add(ExpansionLink(gson.fromJson(rows.getString(1), ExpansionRef::class.java), rows.getString(2)))
            } }
        }
    }

/** 持有 BEGIN IMMEDIATE 后再核对父版本和冲突，失败时不留下记录或回执。 */
internal fun UnderstandingRepository.validateExpansion(db: Connection, record: UnderstandingRecord) {
    val origin = record.expandFrom ?: return
    requireInput(record.parentId == origin.recordId && record.questionId == null, "普通展开不能充当追问")
    origin.checkParent(currentRecord(db, origin.recordId))
    db.prepareStatement("""SELECT record_id FROM record_versions
        WHERE revision=1 AND json_extract(data,'$.expandFrom') IS NOT NULL AND json_extract(data,'$.parentId')=?
        AND json_extract(data,'$.expandFrom.kind')=? AND json_extract(data,'$.expandFrom.id')=?""").use {
        it.setString(1, origin.recordId)
        it.setString(2, origin.kind)
        it.setString(3, origin.id)
        it.executeQuery().use { rows -> if (rows.next()) throw ExistingExpansion(rows.getString(1)) }
    }
}

/** 先独立校验，阻止新答案连到旧节点或引用旧证据。合并后再校验 ID、分组与容量。 */
internal fun UnderstandingRecord.appendRegion(region: UnderstandingGraph): UnderstandingGraph {
    requireInput(expandFrom != null, "只能向普通子图追加独立分组")
    requireInput(region.clusters.isNotEmpty(), "新增内容需要独立分组")
    region.validate()
    val existing = graph.clusters.ifEmpty {
        val occupied = region.clusters.mapTo(hashSetOf()) { it.id }
        val key = generateSequence(0) { it + 1 }.map { "@original$it" }.first { it !in occupied }
        listOf(GraphCluster(key, displayTitle ?: question, graph.nodes.map { it.id }))
    }
    return UnderstandingGraph(
        graph.nodes + region.nodes,
        graph.edges + region.edges,
        graph.evidence + region.evidence,
        existing + region.clusters,
    ).also { it.validate() }
}
