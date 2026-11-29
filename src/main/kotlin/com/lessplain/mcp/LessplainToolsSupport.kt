package com.lessplain.mcp

import com.google.gson.Gson
import com.intellij.mcpserver.McpToolset
import com.intellij.mcpserver.McpToolCallResult
import com.intellij.mcpserver.McpToolCallResultContent
import com.intellij.mcpserver.projectOrNull
import com.lessplain.ide.UnderstandingService
import com.lessplain.ide.commitSourceDocuments
import com.lessplain.ide.resolveSourceInReadAction
import com.lessplain.ide.sourceEvidenceMessage
import com.lessplain.model.SourceAnchor
import com.lessplain.model.UnderstandingContext
import com.lessplain.model.UnderstandingRecord
import com.lessplain.tutorial.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** 统一结构化成功与错误信封。输入保持静态 DTO，输出不再嵌套 JSON 字符串。 */
abstract class LessplainToolsSupport : McpToolset {
    protected val gson = Gson()
    protected suspend fun project() = requireNotNull(currentCoroutineContext().projectOrNull) { "没有活动项目" }
    protected suspend fun tutorial() = project().getService(TutorialService::class.java)
    protected suspend fun graph() = project().getService(UnderstandingService::class.java)
    protected suspend fun writeResult(operation: String, arguments: Any, useTutorialReceipt: Boolean = true, targetId: String? = null,
        afterCommit: suspend (String, JsonObject) -> Unit = { _, _ -> },
        action: suspend (String) -> Any?): McpToolCallResult {
        // 图库拥有事务内回执和删除墓碑，不能由教程缓存绕过它们。
        if (!useTutorialReceipt) return durableResult { action("") }
        return response(resultEnvelope {
            val store = tutorial().store
            val key = com.lessplain.storage.sha256(gson.toJson(listOf(operation, arguments)))
            store.registerToolWrite(key, targetId)
            store.toolReceipt(key)?.let {
                store.flush()
                val reply = store.toolReceipt(key) ?: throw TutorialProblem("NOT_FOUND", "id", "写入结果已被删除")
                val saved = Json.parseToJsonElement(reply) as JsonObject
                if (saved["ok"].toString() == "true") afterCommit(key, saved)
                return@resultEnvelope JsonObject(saved - "unread")
            }
            val value = action(key)
            store.flush()
            store.saveToolReceipt(key, store.toolReceipt(key) ?: success(value).toString())
            store.flush()
            val reply = store.toolReceipt(key) ?: throw TutorialProblem("NOT_FOUND", "id", "写入结果已被删除，无法完成答复")
            val committed = Json.parseToJsonElement(reply) as JsonObject
            if (committed["ok"].toString() == "true") afterCommit(key, committed)
            JsonObject(committed - "unread")
        })
    }
    protected suspend fun tutorialResultSaved(key: String, id: String, isUpdate: Boolean, annotationId: String? = null, stepId: String? = null,
                                             unreadStepIds: Set<String>? = null, unreadFile: Boolean = false) {
        graph().registerResult(com.lessplain.ide.PendingResult(
            "tutorial:$key", null, null, System.currentTimeMillis(), isUpdate = isUpdate,
            targetKind = com.lessplain.ide.ResultTargetKind.TUTORIAL, tutorialId = id,
            annotationId = annotationId, stepId = stepId, unreadStepIds = unreadStepIds, unreadFile = unreadFile,
        ))
    }

    /** 冻结来源或上下文的读取也必须在成功返回 ID 前落盘；反馈消费独立使用 SQLite。 */
    protected suspend fun durableResult(action: suspend () -> Any?): McpToolCallResult = result {
        action().also { tutorial().store.flush() }
    }
    protected suspend fun result(action: suspend () -> Any?): McpToolCallResult = response(resultObject(action))
    private fun response(value: JsonObject) = McpToolCallResult(arrayOf(McpToolCallResultContent.Text(value.toString())), value, value["ok"].toString() != "true")
    private suspend fun resultObject(action: suspend () -> Any?): JsonObject = resultEnvelope { success(action()) }
    private suspend fun resultEnvelope(action: suspend () -> JsonObject): JsonObject = try {
        action()
    } catch (failure: CancellationException) { throw failure
    } catch (failure: Exception) {
        buildJsonObject {
            put("ok", false)
            put("error", buildJsonObject {
                put("code", (failure as? TutorialProblem)?.code ?: "INVALID_STATE")
                put("field", (failure as? TutorialProblem)?.field ?: "")
                put("message", failure.message ?: "操作失败")
                (failure as? TutorialProblem)?.currentRevision?.let { put("currentRevision", it) }
            })
        }
    }

    private fun success(value: Any?): JsonObject = buildJsonObject {
        put("ok", true); put("data", Json.parseToJsonElement(gson.toJson(value)))
    }

    protected fun importContext(service: TutorialService, context: UnderstandingContext, question: String = ""): TutorialContext {
        val sources = context.anchor?.let { listOf(service.sources.registerFrozen(it).id) }.orEmpty()
        return service.store.saveContext(TutorialContext(context.token, question, sources, context.token))
    }

    protected fun graphResult(service: TutorialService, record: UnderstandingRecord, checkSources: Boolean = false): Map<String, Any?> {
        val anchors = mutableMapOf<String, SourceAnchor>()
        fun register(anchor: SourceAnchor): String = service.sources.registerFrozen(anchor).id.also { anchors[it] = anchor }
        val graph = TutorialGraph(
            record.graph.nodes.map { TutorialNode(it.id, it.label, it.anchor?.let(::register), it.kind, it.evidenceIds, it.flowRoles, it.endOutcome) },
            record.graph.edges.map { TutorialEdge(it.id, it.from, it.to, it.summary.orEmpty(), it.relation, it.condition, it.coverage, it.evidenceIds, it.inferred) },
            record.graph.evidence.map { TutorialEvidence(it.id, register(it.anchor), it.note, it.dependencies.map(::register)) },
            record.graph.clusters.map { TutorialCluster(it.id, it.title, it.nodeIds) },
        )
        val issues = if (checkSources && anchors.isNotEmpty()) commitSourceDocuments(service.project) {
            anchors.mapValues { (_, anchor) -> sourceEvidenceMessage(resolveSourceInReadAction(service.project, anchor).located) }
        } else emptyMap()
        return mapOf("id" to record.id, "revision" to record.revision, "title" to (record.displayTitle ?: record.question),
            "parentId" to record.parentId, "graph" to graph,
            "sources" to graph.sourceIds().distinct().map { id -> sourceResult(service.store.source(id), issues[id]) })
    }

    protected fun sourceResult(source: TutorialSource, issue: String?): Any =
        if (issue == null) source
        else gson.toJsonTree(source).asJsonObject.apply { addProperty("sourceIssue", issue) }

    protected suspend fun invalid(field: String, message: String): McpToolCallResult =
        result { throw TutorialProblem("INVALID_INPUT", field, message) }

    protected fun pageStart(limit: Int, cursor: String): Int {
        tutorialRequire(limit in 1..100, "INVALID_LIMIT", "limit", "limit 需为 1..100")
        val start = if (cursor.isEmpty()) 0 else cursor.toIntOrNull() ?: throw TutorialProblem("INVALID_CURSOR", "cursor", "分页游标无效")
        tutorialRequire(start >= 0, "INVALID_CURSOR", "cursor", "分页游标无效")
        return start
    }

    protected fun page(items: List<Any>, total: Int, start: Int): Map<String, Any?> {
        tutorialRequire(start <= total, "INVALID_CURSOR", "cursor", "分页游标超出结果范围")
        val end = start + items.size
        return mapOf("items" to items, "nextCursor" to if (end < total) end.toString() else null)
    }
}
