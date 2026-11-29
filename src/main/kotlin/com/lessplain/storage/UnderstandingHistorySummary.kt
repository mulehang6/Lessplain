package com.lessplain.storage

import com.lessplain.model.UnderstandingRecord

internal data class UnderstandingHistorySummary(val pending: Int, val tutorials: Int)
internal data class UnderstandingHistoryRow(val record: UnderstandingRecord, val summary: UnderstandingHistorySummary)

/** 分页先按根过滤，再汇总这一页。一个子记录可以为根贡献源码、待答和教程引用。 */
internal fun UnderstandingRepository.historyRows(
    query: String,
    limit: Int,
    offset: Int,
    filePath: String? = null,
): List<UnderstandingHistoryRow> = connect().use { db ->
    db.prepareStatement(
        """
        WITH RECURSIVE descendants(root_id, id) AS (
            SELECT id, id FROM records WHERE parent_id IS NULL
            UNION ALL
            SELECT d.root_id, r.id FROM records r JOIN descendants d ON r.parent_id = d.id
        ), page(id, created_at, data) AS (
            SELECT root.id, root.created_at, v.data
            FROM records root JOIN record_versions v ON v.record_id = root.id AND v.revision = root.current_revision
            WHERE root.parent_id IS NULL
              AND (? = '' OR EXISTS (
                  SELECT 1 FROM descendants d JOIN records r ON r.id = d.id
                  JOIN record_versions child ON child.record_id = r.id AND child.revision = r.current_revision
                  WHERE d.root_id = root.id AND (child.question_text LIKE ? ESCAPE '!'
                      OR child.display_title LIKE ? ESCAPE '!' OR EXISTS (
                          SELECT 1 FROM questions q WHERE q.owner_record_id = r.id AND q.text LIKE ? ESCAPE '!'))))
              AND (? IS NULL OR EXISTS (
                  SELECT 1 FROM descendants d JOIN records r ON r.id = d.id
                  JOIN record_versions child ON child.record_id = r.id AND child.revision = r.current_revision
                  WHERE d.root_id = root.id AND (
                      EXISTS (SELECT 1 FROM json_each(child.data, '$.graph.nodes') n
                          WHERE replace(json_extract(n.value, '$.anchor.path'), char(92), '/') = ?)
                      OR EXISTS (SELECT 1 FROM json_each(child.data, '$.graph.evidence') e
                          WHERE replace(json_extract(e.value, '$.anchor.path'), char(92), '/') = ?
                          OR EXISTS (SELECT 1 FROM json_each(e.value, '$.dependencies') dependency
                              WHERE replace(json_extract(dependency.value, '$.path'), char(92), '/') = ?)))))
            ORDER BY root.created_at DESC, root.id DESC LIMIT ? OFFSET ?
        )
        SELECT p.data,
            (SELECT count(*) FROM descendants d
                JOIN contexts c ON json_extract(c.data, '$.recordId') = d.id
                JOIN questions q ON q.context_token = c.token
                WHERE d.root_id = p.id AND q.status = 'pending' AND json_extract(c.data, '$.nodeId') IS NOT NULL),
            (SELECT count(DISTINCT ref.tutorial_id) FROM descendants d
                JOIN material_references ref ON ref.graph_id = d.id
                WHERE d.root_id = p.id AND ref.tutorial_kind IN ('FILE', 'STEP'))
        FROM page p ORDER BY p.created_at DESC, p.id DESC
        """.trimIndent(),
    ).use { statement ->
        statement.setString(1, query.trim())
        (2..4).forEach { statement.setString(it, containsLikePattern(query.trim())) }
        (5..8).forEach { statement.setString(it, filePath?.replace('\\', '/')) }
        statement.setInt(9, limit.coerceIn(1, 500))
        statement.setInt(10, offset.coerceAtLeast(0))
        statement.executeQuery().use { rows -> buildList {
            while (rows.next()) add(UnderstandingHistoryRow(
                gson.readUnderstandingRecord(rows.getString(1)),
                UnderstandingHistorySummary(rows.getInt(2), rows.getInt(3)),
            ))
        } }
    }
}
