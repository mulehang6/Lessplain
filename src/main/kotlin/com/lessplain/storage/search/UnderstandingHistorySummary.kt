package com.lessplain.storage.search

import com.lessplain.model.GraphBasis
import com.lessplain.model.summary
import com.lessplain.storage.RecordHeader
import com.lessplain.storage.UnderstandingRepository
import com.lessplain.storage.containsLikePattern

internal data class UnderstandingHistorySummary(val pending: Int, val basisLabel: String? = null)
internal data class UnderstandingHistoryRow(val record: RecordHeader, val summary: UnderstandingHistorySummary)

/** 文件夹分页只读取根标题，按选出的 ID 递归统计本页。筛选时直接按匹配的根图分页。 */
internal fun UnderstandingRepository.historyRows(
    query: String,
    limit: Int,
    offset: Int,
    filePath: String? = null,
    selectPage: ((List<RecordHeader>) -> List<String>)? = null,
): List<UnderstandingHistoryRow> = connect().use { db ->
    val filter = query.trim()
    val ids = selectPage?.let { select ->
        require(filter.isEmpty() && filePath == null)
        db.autoCommit = false
        val headers = db.prepareStatement("""
            SELECT r.id, COALESCE(v.display_title,v.question_text), r.current_revision
            FROM records r JOIN record_versions v ON v.record_id=r.id AND v.revision=r.current_revision
            WHERE r.parent_id IS NULL ORDER BY r.created_at DESC, r.id DESC
        """.trimIndent()).use { queryHeaders ->
            queryHeaders.executeQuery().use { rows -> buildList {
                while (rows.next()) add(RecordHeader(rows.getString(1), rows.getString(2), rows.getInt(3), null))
            } }
        }
        select(headers)
    }
    val search = if (ids != null) "AND root.id IN (SELECT value FROM json_each(?))"
    else if (filter.isEmpty() && filePath == null) "" else """
        AND EXISTS (
            WITH RECURSIVE family(id) AS (
                SELECT root.id UNION ALL
                SELECT r.id FROM records r JOIN family f ON r.parent_id=f.id
            )
            SELECT 1 WHERE (?='' OR EXISTS (
                SELECT 1 FROM family f JOIN records r ON r.id=f.id
                JOIN record_versions v ON v.record_id=r.id AND v.revision=r.current_revision
                WHERE v.question_text LIKE ? ESCAPE '!' OR v.display_title LIKE ? ESCAPE '!' OR EXISTS (
                    SELECT 1 FROM questions q WHERE q.owner_record_id=f.id AND q.text LIKE ? ESCAPE '!')))
                AND (? IS NULL OR EXISTS (
                    SELECT 1 FROM family f JOIN source_lookup s ON s.record_id=f.id WHERE s.path=?))
        )
    """
    val result = db.prepareStatement(
        """
        WITH RECURSIVE page AS MATERIALIZED (
            SELECT root.id, root.created_at, root.current_revision FROM records root
            WHERE root.parent_id IS NULL $search
            ORDER BY root.created_at DESC, root.id DESC LIMIT ? OFFSET ?
        ), descendants(root_id, id) AS (
            SELECT id, id FROM page
            UNION ALL
            SELECT d.root_id, r.id FROM records r JOIN descendants d ON r.parent_id=d.id
        )
        SELECT p.id, COALESCE(v.display_title,v.question_text), p.current_revision,
            (SELECT count(*) FROM descendants d
                JOIN contexts c ON json_extract(c.data, '$.recordId') = d.id
                JOIN questions q ON q.context_token = c.token
                WHERE d.root_id=p.id AND q.status='pending'
                AND COALESCE(json_extract(c.data, '$.nodeId'), json_extract(c.data, '$.edgeSource.edge.id')) IS NOT NULL),
            p.created_at, json_extract(v.data, '$.basis')
        FROM page p JOIN record_versions v ON v.record_id=p.id AND v.revision=p.current_revision
        ORDER BY p.created_at DESC, p.id DESC
        """.trimIndent(),
    ).use { statement ->
        var index = 1
        if (ids != null) statement.setString(index++, gson.toJson(ids))
        else if (search.isNotEmpty()) {
            statement.setString(index++, filter)
            repeat(3) { statement.setString(index++, containsLikePattern(filter)) }
            repeat(2) { statement.setString(index++, filePath?.replace('\\', '/')) }
        }
        statement.setInt(index++, ids?.size ?: limit.coerceIn(1, 500))
        statement.setInt(index, offset.coerceAtLeast(0))
        statement.executeQuery().use { rows -> buildList {
            while (rows.next()) add(UnderstandingHistoryRow(
                RecordHeader(rows.getString(1), rows.getString(2), rows.getInt(3), null),
                UnderstandingHistorySummary(rows.getInt(4), gson.fromJson(rows.getString(6), GraphBasis::class.java).summary(rows.getLong(5))),
            ))
        } }
    }
    if (ids != null) db.commit()
    result
}

/** 未读列表只需要根 ID。兼容仍在问题表中的回答和已经转为子图的追问。 */
internal fun UnderstandingRepository.questionRoots(ids: Set<String>): Map<String, String> {
    if (ids.isEmpty()) return emptyMap()
    return connect().use { db ->
        db.prepareStatement(
            """
            WITH RECURSIVE wanted(id) AS (SELECT value FROM json_each(?)),
            owners(id, owner_id, token) AS (
                SELECT q.id, q.owner_record_id, q.context_token FROM wanted w JOIN questions q ON q.id=w.id
                UNION ALL
                SELECT w.id, r.parent_id, json_extract(v.data,'$.contextToken')
                FROM wanted w JOIN record_versions v ON json_extract(v.data,'$.questionId')=w.id
                JOIN records r ON r.id=v.record_id AND r.current_revision=v.revision
                WHERE NOT EXISTS (SELECT 1 FROM questions q WHERE q.id=w.id)
            ), path(id, record_id) AS (
                SELECT o.id, COALESCE(o.owner_id,json_extract(c.data,'$.recordId'))
                FROM owners o JOIN contexts c ON c.token=o.token
                WHERE json_extract(c.data,'$.nodeId') IS NOT NULL
                UNION
                SELECT p.id, r.parent_id FROM path p JOIN records r ON r.id=p.record_id WHERE r.parent_id IS NOT NULL
            )
            SELECT p.id, r.id FROM path p JOIN records r ON r.id=p.record_id WHERE r.parent_id IS NULL
            """.trimIndent(),
        ).use { statement ->
            statement.setString(1, gson.toJson(ids))
            statement.executeQuery().use { rows -> buildMap { while (rows.next()) put(rows.getString(1), rows.getString(2)) } }
        }
    }
}

/** 普通子图没有问题 ID，按真实父链将未读结果归到根历史。 */
internal fun UnderstandingRepository.recordRoots(ids: Set<String>): Map<String, String> {
    if (ids.isEmpty()) return emptyMap()
    return connect().use { db ->
        db.prepareStatement("""WITH RECURSIVE path(id, ancestor) AS (
            SELECT value,value FROM json_each(?)
            UNION SELECT p.id, r.parent_id FROM path p JOIN records r ON r.id=p.ancestor WHERE r.parent_id IS NOT NULL
        ) SELECT p.id, r.id FROM path p JOIN records r ON r.id=p.ancestor WHERE r.parent_id IS NULL""").use { statement ->
            statement.setString(1, gson.toJson(ids))
            statement.executeQuery().use { rows -> buildMap { while (rows.next()) put(rows.getString(1), rows.getString(2)) } }
        }
    }
}
