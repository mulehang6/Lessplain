package com.lessplain.storage.questions

import com.lessplain.model.GraphQuestionResolution
import com.lessplain.model.UnderstandingQuestion
import com.lessplain.model.UnderstandingRecord
import com.lessplain.model.requireInput
import com.lessplain.storage.UnderstandingRepository
import java.sql.Connection

/** 只接受原记录或冻结入口的子图。在写入图的事务内关闭待答。 */
internal fun UnderstandingRepository.resolveGraphQuestion(
    db: Connection,
    snapshot: UnderstandingQuestion,
    result: UnderstandingRecord,
    fromContext: String? = null,
) {
    val question = readQuestion(db, snapshot.id)
    requireInput(question == snapshot, "注释已更新，请重新读取")
    val legacy = question.status == "answered" && question.resolution == null &&
        db.prepareStatement("SELECT 1 FROM answers WHERE question_id=? LIMIT 1").use { statement ->
            statement.setString(1, question.id)
            statement.executeQuery().use { it.next() }
        }
    requireInput(question.status == "pending" || legacy, "注释已经取消或已有图答复")
    requireInput(fromContext == null || fromContext == question.contextToken, "制图上下文与原问题不一致")
    val source = readContext(db, question.contextToken)
    val parent = result.expandFrom
    val edgeId = source.edgeSource?.edge?.id
    val matches = when {
        source.recordId == null -> result.parentId == null && result.contextToken == source.token
        source.recordId == result.id -> true
        parent == null || parent.recordId != source.recordId -> false
        edgeId != null -> parent.kind == "edge" && parent.id == edgeId
        else -> parent.kind == "node" && parent.id == source.nodeId
    }
    requireInput(matches, "答复必须写回原图或原提问入口的子图")
    val resolved = question.copy(status = "answered", resolution = GraphQuestionResolution(result.id, result.revision))
    db.prepareStatement("UPDATE questions SET status='answered', data=? WHERE id=?").use { statement ->
        statement.setString(1, gson.toJson(resolved))
        statement.setString(2, question.id)
        requireInput(statement.executeUpdate() == 1, "该问题已有图答复")
    }
}
