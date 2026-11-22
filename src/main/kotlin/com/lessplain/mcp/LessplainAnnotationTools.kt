package com.lessplain.mcp

import com.intellij.mcpserver.annotations.McpDescription
import com.intellij.mcpserver.annotations.McpTool
import com.lessplain.storage.questionsPage
import com.lessplain.storage.answerMaterialQuestion
import com.lessplain.storage.readQuestion
import com.lessplain.storage.sha256
import com.lessplain.storage.PendingNoteItem
import com.lessplain.storage.consumeReadFeedback
import com.lessplain.tutorial.*
import com.intellij.mcpserver.McpToolCallResult

class LessplainAnnotationTools : LessplainToolsSupport() {
    @McpTool(name = "lessplain_annotations_list")
    @McpDescription("查询当前项目或指定产物的笔记/追问/反馈。status=pending 仅返回已提交待答问题；返回冻结来源，读取不删除记录。")
    suspend fun annotations(
        @McpDescription("教程或图的 ID，省略时查询当前项目。") materialId: String? = null,
        @McpDescription("批注类型，可选 note、question 或 feedback。") kind: String = "question",
        @McpDescription("状态过滤。pending 表示已提交待答，空字符串查询所有状态。") status: String = "",
        @McpDescription("每页条数，范围为 1 到 100。") limit: Int = 20,
        @McpDescription("上一页返回的 nextCursor，首次查询留空。") cursor: String = "",
    ): McpToolCallResult = durableResult {
        val tutorials = tutorial(); val graphs = graph()
        tutorialRequire(kind in setOf("note", "question", "feedback"), "INVALID_KIND", "kind", "kind 为 note/question/feedback")
        val start = pageStart(limit, cursor)
        val annotations = tutorials.store.annotations(materialId).filter { !it.isEmptyDraft && it.kind == kind && (status.isBlank() || it.status == status) }
        val items = annotations.drop(start).take(limit).map { annotation ->
            mapOf("id" to annotation.id, "questionId" to annotation.id.takeIf { annotation.kind == "question" },
                "materialId" to annotation.materialId, "kind" to annotation.kind, "status" to annotation.status,
                "text" to annotation.text, "quote" to annotation.quote, "orphaned" to annotation.orphaned,
                "answer" to annotation.answer, "answerMaterialId" to annotation.answerMaterialId,
                "stepId" to annotation.stepId, "stepSourceId" to annotation.stepSourceId,
                "context" to annotation.contextId?.let(tutorials.store::context))
        }.toMutableList<Map<String, Any?>>()
        var total = annotations.size
        if (kind != "note" && (materialId == null || !materialId.startsWith("tut_"))) {
            val questions = graphs.repository.questionsPage(materialId, status.ifBlank { "" }, kind == "feedback",
                (start - annotations.size).coerceAtLeast(0), limit - items.size)
            total += questions.total
            questions.items.forEach { question ->
                val frozen = graphs.core.context(question.contextToken)
                val context = importContext(tutorials, frozen, question.text)
                items += mapOf("id" to question.id, "questionId" to question.id, "kind" to "question", "feedbackEligible" to (frozen.nodeId != null), "status" to question.status, "text" to question.text, "materialId" to question.ownerRecordId, "context" to context,
                    "answers" to graphs.repository.answersForQuestion(question.id))
            }
        }
        val sourceIds = items.mapNotNull { it["context"] as? TutorialContext }.flatMap { it.sourceIds }.distinct()
        page(items, total, start) + ("sources" to sourceIds.map(tutorials.store::source))
    }

    @McpTool(name = "lessplain_question_answer")
    @McpDescription("按问题 ID 回答已提交问题，可附已创建产物 ID。回答属于冻结来源，不依赖活动标签，不覆盖笔记或正文。")
    suspend fun answer(
        @McpDescription("已提交问题的 questionId。") questionId: String,
        @McpDescription("用于保存答复的 Markdown 正文。") markdown: String,
        @McpDescription("可选的关联教程或理解图 ID，产物须已创建。") materialId: String? = null,
    ): McpToolCallResult {
        if (questionId.startsWith("q_")) {
            return writeResult("question_answer", listOf(questionId, markdown, materialId), targetId = questionId) { key ->
                validateAnswer(markdown, materialId)
                tutorial().answer(questionId, markdown, materialId, key)
            }
        }
        // 图和独立源码问题的答复及回执已在 SQLite 的同一个事务中提交。
        return result {
            validateAnswer(markdown, materialId)
            val graphs = graph()
            graphs.repository.answerMaterialQuestion(questionId, markdown, materialId).also { graphs.notifyChanged() }
        }
    }

    private suspend fun validateAnswer(markdown: String, materialId: String?) {
        tutorialRequire(markdown.isNotBlank(), "EMPTY_ANSWER", "markdown", "回答不能为空")
        if (materialId == null) return
        if (materialId.startsWith("tut_")) tutorial().store.record(materialId) else graph().repository.getRecord(materialId)
    }

    @McpTool(name = "lessplain_feedback_consume")
    @McpDescription("显式消费已读取的缺陷反馈：返回全文，再清理指定反馈。源码追问不能用此工具消费，普通读取无此副作用。")
    suspend fun feedback(
        @McpDescription("从 annotations_list 读到的待处理图节点反馈 ID。") ids: List<String>,
    ): McpToolCallResult = result {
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
