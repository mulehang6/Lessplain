package com.lessplain.storage

/** 层级菜单只需要追问的起点、目标及顺序。通过记录索引限定子树，不读取叶子图的正文。 */
internal data class QuestionLink(val parentId: String, val nodeId: String, val childId: String)

internal fun UnderstandingRepository.questionLinks(root: String): List<QuestionLink> = connect().use { db ->
    db.prepareStatement(
        """
        WITH RECURSIVE family(id) AS (
            SELECT id FROM records WHERE id=?
            UNION
            SELECT r.id FROM family f JOIN records r ON r.parent_id=f.id
        )
        SELECT r.parent_id, json_extract(c.data,'$.nodeId'), r.id
        FROM family f JOIN records r ON r.id=f.id
        JOIN record_versions v ON v.record_id=r.id AND v.revision=r.current_revision
        LEFT JOIN questions q ON q.id=json_extract(v.data,'$.questionId')
        JOIN contexts c ON c.token=COALESCE(q.context_token,json_extract(v.data,'$.contextToken'))
        WHERE r.id<>? AND json_extract(v.data,'$.questionId') IS NOT NULL
            AND json_extract(c.data,'$.nodeId') IS NOT NULL
        ORDER BY COALESCE(json_extract(q.data,'$.createdAt'),r.created_at), json_extract(v.data,'$.questionId')
        """.trimIndent(),
    ).use { statement ->
        statement.setString(1, root)
        statement.setString(2, root)
        statement.executeQuery().use { rows -> buildList {
            while (rows.next()) add(QuestionLink(rows.getString(1), rows.getString(2), rows.getString(3)))
        } }
    }
}
