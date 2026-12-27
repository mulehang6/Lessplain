package com.lessplain.mcp

import com.google.gson.Gson
import com.intellij.mcpserver.McpToolCallResult
import com.intellij.mcpserver.McpToolCallResultContent
import com.intellij.mcpserver.McpToolset
import com.intellij.mcpserver.projectOrNull
import com.lessplain.ide.UnderstandingService
import com.lessplain.ide.source.anchor.commitSourceDocuments
import com.lessplain.ide.source.resolveSourceInReadAction
import com.lessplain.ide.source.sourceEvidenceMessage
import com.lessplain.model.SourceAnchor
import com.lessplain.model.UnderstandingContext
import com.lessplain.model.UnderstandingRecord
import com.lessplain.storage.records.ExistingExpansion
import com.lessplain.storage.records.expansions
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
    protected suspend fun inputs() = GraphInputs(graph())
    protected suspend fun graph() = project().getService(UnderstandingService::class.java)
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
                if (failure is ExistingExpansion) {
                    put("code", "ALREADY_EXISTS")
                    put("field", "expandFrom")
                    put("childId", failure.childId)
                } else {
                    put("code", (failure as? GraphInputProblem)?.code ?: "INVALID_STATE")
                    put("field", (failure as? GraphInputProblem)?.field ?: "")
                }
                put("message", failure.message ?: "操作失败")
                (failure as? GraphInputProblem)?.currentRevision?.let { put("currentRevision", it) }
            })
        }
    }

    private fun success(value: Any?): JsonObject = buildJsonObject {
        put("ok", true); put("data", Json.parseToJsonElement(gson.toJson(value)))
    }

    protected fun importContext(service: GraphInputs, context: UnderstandingContext, question: String = ""): FrozenContext {
        val sources = context.anchor?.let { listOf(service.registerFrozen(it).id) }.orEmpty()
        return service.saveContext(FrozenContext(context.token, question, sources, context.token, createdAt = context.createdAt, detail = context.detail))
    }

    protected fun graphResult(service: GraphInputs, record: UnderstandingRecord, checkSources: Boolean = false): Map<String, Any?> {
        val snapshots = service.registerAll(buildSet {
            record.graph.nodes.mapNotNullTo(this) { it.anchor }
            record.graph.evidence.forEach { item ->
                add(item.anchor)
                addAll(item.dependencies)
            }
        })
        val anchors = snapshots.keys.associateBy { snapshots.getValue(it).id }
        fun register(anchor: SourceAnchor): String = snapshots.getValue(anchor).id
        val graph = GraphInput(
            record.graph.nodes.map { NodeInput(it.id, it.label, it.anchor?.let(::register), it.kind, it.evidenceIds, it.flowRoles, it.endOutcome, it.citation, it.detailFiles) },
            record.graph.edges.map { EdgeInput(it.id, it.from, it.to, it.summary.orEmpty(), it.relation, it.condition, it.coverage, it.evidenceIds, it.inferred) },
            record.graph.evidence.map { EvidenceInput(it.id, register(it.anchor), it.note, it.dependencies.map(::register)) },
            record.graph.clusters.map { ClusterInput(it.id, it.title, it.nodeIds, it.parents) },
        )
        val issues = if (!checkSources || anchors.isEmpty()) emptyMap()
        else if (record.basis?.kind == "comparison") {
            val comparison = com.lessplain.explore.changes.ComparisonSources(
                java.nio.file.Path.of(requireNotNull(service.project.basePath)), record.basis,
            )
            anchors.mapValues { (_, anchor) -> comparison.issue(anchor) }
        } else commitSourceDocuments(service.project) {
            anchors.mapValues { (_, anchor) -> sourceEvidenceMessage(resolveSourceInReadAction(service.project, anchor).located) }
        }
        return mapOf("id" to record.id, "revision" to record.revision, "title" to (record.displayTitle ?: record.question),
            "parentId" to record.parentId, "graph" to graph, "expandFrom" to record.expandFrom,
            "basis" to record.basis, "expansions" to service.expansions(record.id),
            "sources" to anchors.keys.map { id -> sourceResult(service.source(id), issues[id]) })
    }

    protected fun sourceResult(source: FrozenSource, issue: String?): Any =
        if (issue == null) source
        else gson.toJsonTree(source).asJsonObject.apply { addProperty("sourceIssue", issue) }

    protected suspend fun invalid(field: String, message: String): McpToolCallResult =
        result { throw GraphInputProblem("INVALID_INPUT", field, message) }

    protected fun pageStart(limit: Int, cursor: String): Int {
        requireInputField(limit in 1..100, "INVALID_LIMIT", "limit", "limit 需为 1..100")
        val start = if (cursor.isEmpty()) 0 else cursor.toIntOrNull() ?: throw GraphInputProblem("INVALID_CURSOR", "cursor", "分页游标无效")
        requireInputField(start >= 0, "INVALID_CURSOR", "cursor", "分页游标无效")
        return start
    }

    protected fun page(items: List<Any>, total: Int, start: Int): Map<String, Any?> {
        requireInputField(start <= total, "INVALID_CURSOR", "cursor", "分页游标超出结果范围")
        val end = start + items.size
        return mapOf("items" to items, "nextCursor" to if (end < total) end.toString() else null)
    }
}
