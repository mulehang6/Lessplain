package com.lessplain.storage.questions

import com.lessplain.model.UnderstandingQuestion
import com.lessplain.model.requireInput
import com.lessplain.storage.UnderstandingRepository

/** 取消保留引用的上下文快照，不能删除已回答的子图。 */
fun UnderstandingRepository.cancelPendingQuestion(questionId: String) = write { db ->
    db.prepareStatement("UPDATE questions SET status='cancelled' WHERE id=? AND status='pending'").use { statement ->
        statement.setString(1, questionId)
        requireInput(statement.executeUpdate() == 1, "注释已回答、已取消或不存在，请刷新")
    }
}

/** 节点与连线各按自己的快照字段查询，允许使用相同 ID。 */
fun UnderstandingRepository.pendingQuestionsForNode(recordId: String, nodeId: String): List<UnderstandingQuestion> =
    pendingQuestionsAt(recordId, nodeId, "$.nodeId")

internal fun UnderstandingRepository.pendingQuestionsForEdge(recordId: String, edgeId: String): List<UnderstandingQuestion> =
    pendingQuestionsAt(recordId, edgeId, "$.edgeSource.edge.id")

private fun UnderstandingRepository.pendingQuestionsAt(
    recordId: String, targetId: String, targetPath: String,
): List<UnderstandingQuestion> =
    connect().use { db ->
        val result = mutableListOf<UnderstandingQuestion>()
        db.prepareStatement(
            "SELECT q.data, q.owner_record_id, q.status FROM questions q " +
                "JOIN contexts c ON c.token=q.context_token " +
                "WHERE q.status='pending' AND json_extract(c.data, '$.recordId')=? " +
                "AND json_extract(c.data, ?)=? ORDER BY q.rowid",
        ).use { statement ->
            statement.setString(1, recordId)
            statement.setString(2, targetPath)
            statement.setString(3, targetId)
            statement.executeQuery().use { rows ->
                while (rows.next()) result += gson.fromJson(rows.getString(1), UnderstandingQuestion::class.java).copy(
                    ownerRecordId = rows.getString(2), status = rows.getString(3),
                )
            }
        }
        result
    }
