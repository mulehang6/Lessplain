package com.lessplain.storage.questions

import com.lessplain.model.UnderstandingContext
import com.lessplain.model.UnderstandingQuestion
import com.lessplain.model.UnifiedPendingItem
import com.lessplain.storage.UnderstandingRepository

/** 一次查询读取各根图下的待答，包含由绑定源码选区提交的问题。 */
internal fun UnderstandingRepository.projectPendingQuestions(): List<UnifiedPendingItem> = connect().use { db ->
    db.prepareStatement(
        "WITH RECURSIVE scope(id, root_id) AS (SELECT id, id FROM records WHERE parent_id IS NULL UNION " +
            "SELECT r.id, s.root_id FROM records r JOIN scope s ON r.parent_id=s.id) " +
            "SELECT q.data, c.data, COALESCE(v.display_title, v.question_text), s.root_id " +
            "FROM scope s JOIN contexts c ON json_extract(c.data, '$.recordId')=s.id " +
            "JOIN questions q ON q.context_token=c.token JOIN records r ON r.id=s.id " +
            "JOIN record_versions v ON v.record_id=r.id AND v.revision=r.current_revision " +
            "WHERE q.status='pending' AND COALESCE(json_extract(c.data, '$.nodeId'), " +
            "json_extract(c.data, '$.edgeSource.edge.id')) IS NOT NULL ORDER BY q.rowid",
    ).use { statement ->
        statement.executeQuery().use { rows -> buildList {
            while (rows.next()) {
                val question = gson.fromJson(rows.getString(1), UnderstandingQuestion::class.java)
                val context = gson.fromJson(rows.getString(2), UnderstandingContext::class.java)
                val edge = context.edgeSource
                val location = edge?.let { "${it.fromLabel} → ${it.toLabel}" } ?: context.anchor?.path ?: context.nodeId.orEmpty()
                add(UnifiedPendingItem(question.id, rows.getString(3), location, question.text,
                    graphScopeId = rows.getString(4), contextId = context.token))
            }
        } }
    }
}
