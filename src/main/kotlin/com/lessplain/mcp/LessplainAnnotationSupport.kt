package com.lessplain.mcp

import com.intellij.mcpserver.McpToolCallResult
import com.lessplain.storage.questions.PendingNoteItem
import com.lessplain.storage.questions.consumeReadFeedback
import com.lessplain.storage.questions.readQuestion
import com.lessplain.storage.questionsPage
import com.lessplain.storage.sha256

/** 图问题的来源、答复与反馈回执。 */
abstract class LessplainAnnotationSupport : LessplainToolsSupport() {
    protected suspend fun graphAnnotations(id: String?, status: String, feedback: Boolean, limit: Int, cursor: String): McpToolCallResult =
        result {
            val inputs = inputs()
            val graphs = graph()
            val start = pageStart(limit, cursor)
            val questions = graphs.repository.questionsPage(id, status, feedback, start, limit)
            val items = questions.items.map { question ->
                val frozen = graphs.core.context(question.contextToken)
                val context = importContext(inputs, frozen, question.text)
                mapOf("id" to question.id, "questionId" to question.id, "kind" to "question", "feedbackEligible" to (frozen.nodeId != null),
                    "status" to question.status, "text" to question.text, "materialId" to question.ownerRecordId, "context" to context, "graphContext" to frozen,
                    "resolution" to question.resolution)
            }
            page(items, questions.total, start) + ("sources" to annotationSources(items).map(inputs::source))
        }

    private fun annotationSources(items: List<Map<String, Any?>>) =
        items.mapNotNull { it["context"] as? FrozenContext }.flatMap { it.sourceIds }.distinct()

    protected suspend fun consumeFeedback(ids: List<String>): McpToolCallResult = result {
        val service = graph()
        val normalized = ids.distinct().sorted()
        val payload = gson.toJson(normalized)
        // 回执与反馈在同一数据库事务内持久化。
        val response = service.repository.request("feedback:${sha256(payload)}", "feedback_consume", payload) { db ->
            val questions = normalized.map { service.repository.readQuestion(db, it) }
            requireInputField(questions.all { it.status == "pending" && service.core.context(it.contextToken).nodeId != null }, "NOT_FEEDBACK", "ids", "只允许显式指定图节点上的待处理反馈；源码独立问题不能消费")
            val items = questions.map { question -> PendingNoteItem(question.id, question.text, service.core.context(question.contextToken)) }
            val serialized = gson.toJson(mapOf("feedback" to items, "consumedIds" to normalized))
            service.repository.consumeReadFeedback(db, items)
            serialized
        }
        service.notifyChanged()
        com.google.gson.JsonParser.parseString(response)
    }
}
