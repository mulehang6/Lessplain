package com.lessplain.mcp

import com.intellij.mcpserver.McpToolCallResult
import com.lessplain.storage.PendingNoteItem
import com.lessplain.storage.answerMaterialQuestion
import com.lessplain.storage.consumeReadFeedback
import com.lessplain.storage.questionsPage
import com.lessplain.storage.readQuestion
import com.lessplain.storage.sha256
import com.lessplain.tutorial.*
import com.lessplain.tutorial.annotation.isEmptyDraft
import com.lessplain.tutorial.markdown.sourceIds
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

@Serializable
data class LessplainAnswerInput(val questionId: String, val markdown: String, val materialId: String? = null)

/** 两类材料共用答复规则，查询各自的来源和持久化记录。 */
abstract class LessplainAnnotationSupport : LessplainToolsSupport() {
    protected suspend fun tutorialAnnotations(id: String?, kind: String, status: String, limit: Int, cursor: String): McpToolCallResult =
        durableResult {
            val store = tutorial().store
            tutorialRequire(kind in setOf("", "note", "question"), "INVALID_KIND", "kind", "kind 为 note 或 question")
            val start = pageStart(limit, cursor)
            val all = if (id?.startsWith("note_") == true || id?.startsWith("q_") == true) listOf(store.annotation(id))
            else store.annotations(id)
            val annotations = all.filter { !it.isEmptyDraft && (kind.isBlank() || it.kind == kind) && (status.isBlank() || it.status == status) }
            val items = annotations.drop(start).take(limit).map { annotation ->
                mapOf("id" to annotation.id, "questionId" to annotation.id.takeIf { annotation.kind == "question" },
                    "materialId" to annotation.materialId, "kind" to annotation.kind, "status" to annotation.status,
                    "text" to annotation.text, "quote" to annotation.quote, "orphaned" to annotation.orphaned,
                    "answer" to annotation.answer, "answerMaterialId" to annotation.answerMaterialId,
                    "stepId" to annotation.stepId, "stepSourceId" to annotation.stepSourceId,
                    "context" to annotation.contextId?.let(store::context))
            }
            page(items, annotations.size, start) + ("sources" to annotationSources(items).map(store::source))
        }

    protected suspend fun graphAnnotations(id: String?, status: String, feedback: Boolean, limit: Int, cursor: String): McpToolCallResult =
        durableResult {
            val tutorials = tutorial()
            val graphs = graph()
            val start = pageStart(limit, cursor)
            val questions = graphs.repository.questionsPage(id, status, feedback, start, limit)
            val items = questions.items.map { question ->
                val frozen = graphs.core.context(question.contextToken)
                val context = importContext(tutorials, frozen, question.text)
                mapOf("id" to question.id, "questionId" to question.id, "kind" to "question", "feedbackEligible" to (frozen.nodeId != null),
                    "status" to question.status, "text" to question.text, "materialId" to question.ownerRecordId, "context" to context,
                    "answers" to graphs.repository.answersForQuestion(question.id))
            }
            page(items, questions.total, start) + ("sources" to annotationSources(items).map(tutorials.store::source))
        }

    private fun annotationSources(items: List<Map<String, Any?>>) =
        items.mapNotNull { it["context"] as? TutorialContext }.flatMap { it.sourceIds }.distinct()

    protected suspend fun answerTutorial(value: LessplainAnswerInput): McpToolCallResult {
        val (questionId, markdown, materialId) = value
        if (!questionId.startsWith("q_")) return invalid("questionId", "需要教程追问的 ID")
        return writeResult("question_answer", listOf(questionId, markdown, materialId), targetId = questionId, afterCommit = { key, reply ->
            val item = reply.getValue("data").jsonObject
            tutorialResultSaved(key, item.getValue("materialId").jsonPrimitive.content, true, questionId,
                item["stepId"]?.jsonPrimitive?.contentOrNull)
        }) { key ->
            validateAnswer(value)
            tutorial().answer(questionId, markdown, materialId, key)
        }
    }

    protected suspend fun answerGraph(value: LessplainAnswerInput): McpToolCallResult = result {
        val (questionId, markdown, materialId) = value
        validateAnswer(value)
        val graphs = graph()
        val question = graphs.repository.getQuestion(questionId)
        val owner = question.ownerRecordId ?: graphs.repository.getContext(question.contextToken).recordId
        graphs.repository.answerMaterialQuestion(questionId, markdown, materialId).also {
            graphs.resultSaved(recordId = owner, questionId = questionId, answerId = it.id)
        }
    }

    private suspend fun validateAnswer(value: LessplainAnswerInput) {
        tutorialRequire(value.markdown.isNotBlank(), "EMPTY_ANSWER", "markdown", "回答不能为空")
        val materialId = value.materialId ?: return
        if (materialId.startsWith("tut_")) tutorial().store.record(materialId) else graph().repository.getRecord(materialId)
    }

    protected suspend fun consumeFeedback(ids: List<String>): McpToolCallResult = result {
        val service = graph()
        val normalized = ids.distinct().sorted()
        val payload = gson.toJson(normalized)
        // 回执与反馈在同一数据库事务内持久化，不依赖教程文件的异步写入。
        val response = service.repository.request("feedback:${sha256(payload)}", "feedback_consume", payload) { db ->
            val questions = normalized.map { service.repository.readQuestion(db, it) }
            tutorialRequire(questions.all { it.status == "pending" && service.core.context(it.contextToken).nodeId != null }, "NOT_FEEDBACK", "ids", "只允许显式指定图节点上的待处理反馈；源码独立问题不能消费")
            val items = questions.map { question -> PendingNoteItem(question.id, question.text, service.core.context(question.contextToken)) }
            val serialized = gson.toJson(mapOf("feedback" to items, "consumedIds" to normalized))
            service.repository.consumeReadFeedback(db, items)
            serialized
        }
        service.notifyChanged()
        com.google.gson.JsonParser.parseString(response)
    }
}
