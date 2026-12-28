package com.lessplain.mcp

import com.intellij.mcpserver.McpToolCallResult
import com.intellij.mcpserver.annotations.McpDescription
import com.intellij.mcpserver.annotations.McpTool
import com.lessplain.model.*
import com.lessplain.model.UNDERSTANDING_SCHEMA_REVISION
import com.lessplain.model.UnderstandingRevisionConflict
import com.lessplain.model.graph.ClusterUpdate
import com.lessplain.storage.recordHeaders
import com.lessplain.storage.records.getRecordVersion
import com.lessplain.storage.sha256

class LessplainGraphTools : LessplainAnnotationSupport() {
    @McpTool(name = "lessplain_graph_create")
    @McpDescription("创建理解图，根图省略 parentId 和 expandFrom。仅 kind=concept 的概念节点无需源码，不可带定位或细讲。函数节点的 sourceId 只关注函数签名；调用与逻辑块节点关注完整片段。使用 source_resolve 取引用，同文件重名时扩大 context 消歧，focus 保持签名。")
    suspend fun graphCreate(
        @McpDescription("冻结上下文的 contextId。") contextId: String,
        @McpDescription("显示在图和历史记录中的标题。") title: String,
        @McpDescription("分支概览用 kind=concept 和 change.before、change.after 对照行为，独立变化传空 edges，不绑定源码。节点的 detailFiles 是有序讲解文件，steps 为文件内的分支，body 在源码气泡显示。可用 evidenceId 指向本节点的证据。") graph: GraphInput,
        @McpDescription("旧版父记录归属，不与普通展开同时使用。") parentId: String? = null,
        @McpDescription("普通子图的父记录 recordId、revision、kind(node 或 edge) 和入口 id。") expandFrom: ExpansionRef? = null,
        @McpDescription("指定 commit 或 comparison，省略时记录保存时的工作区。") basis: BasisInput? = null,
        @McpDescription("答复注释时传原问题 ID 和冻结 contextId。图内问题必须通过 expandFrom 指定原节点或连线。") questionId: String? = null,
    ): McpToolCallResult = result {
        val inputs = inputs(); val graphs = graph()
        requireInputField(parentId == null || expandFrom == null, "INVALID_INPUT", "expandFrom", "不能同时指定 parentId")
        val request = sha256(gson.toJson(listOf("graph_create", contextId, title, graph, parentId) + listOfNotNull(expandFrom, basis, questionId)))
        val record = graphs.repository.replayGraphRequest(request) ?: run {
            val context = try { inputs.context(contextId) } catch (_: GraphInputProblem) { importContext(inputs, graphs.core.context(contextId)) }
            val placement = when {
                expandFrom != null -> "expand"
                parentId != null -> "explicit"
                else -> "root"
            }
            try {
                if (expandFrom != null) {
                    requireInputField(expandFrom.kind in setOf("node", "edge"), "INVALID_INPUT",
                        "expandFrom.kind", "入口类型必须为 node 或 edge")
                    requireInputField(graphs.repository.recordExists(expandFrom.recordId), "NOT_FOUND",
                        "expandFrom.recordId", "父记录不存在")
                    val parent = graphs.repository.getRecord(expandFrom.recordId)
                    try {
                        expandFrom.checkParent(parent)
                    } catch (failure: UnderstandingInputException) {
                        throw GraphInputProblem("NOT_FOUND", "expandFrom.id", failure.message ?: "展开入口不存在")
                    }
                }
                graphs.core.present(UNDERSTANDING_SCHEMA_REVISION, request, context.question.ifBlank { title },
                    graph.toUnderstanding(inputs::anchor), placement, context.graphContextToken, parentId = parentId,
                     displayTitle = title, expandFrom = expandFrom, basis = sampleBasis(inputs.project, basis),
                     resolvesQuestionId = questionId)
            } catch (conflict: UnderstandingRevisionConflict) {
                throw GraphInputProblem("REVISION_CONFLICT", "expandFrom.revision", "父图已更新", conflict.currentRevision)
            }
        }
        graphs.resultSaved(recordId = record.id, questionId = questionId ?: record.questionId, revision = record.revision)
        graphResult(inputs, record)
    }

    @McpTool(name = "lessplain_graph_read")
    @McpDescription("搜索理解图、按 ID 读取理解图，或读取图侧问题和反馈候选。图详情的失效源码在 sources 中附有 sourceIssue。")
    suspend fun read(
        @McpDescription("图 ID。materials 下省略则查询列表，questions/feedback 下省略则查看整个项目。") id: String? = null,
        @McpDescription("materials、evidence（id 为图，query 为单个节点 ID）、questions 或 feedback。") view: String = "materials",
        @McpDescription("在图列表搜索标题或问题。") query: String = "",
        @McpDescription("问题状态。可用 pending 只看待答。") status: String = "",
        @McpDescription("每页条数，1 到 100。") limit: Int = 20,
        @McpDescription("查询下一页使用的 nextCursor。") cursor: String = "",
    ): McpToolCallResult = when (view) {
        "evidence" -> result {
            val record = graph().repository.getRecord(requireNotNull(id))
            val node = record.graph.nodes.single { it.id == query }
            requireInputField(node.kind != "concept", "NO_EVIDENCE", "query", "概念节点没有源码依据")
            val material = requireNotNull(com.lessplain.explore.materials.inspectMaterial(project(), record, node))
            require(material.reason == null) { material.state }
            val sources = inputs()
            mapOf("citation" to material.citation, "label" to node.label, "state" to material.state,
                "sourceId" to sources.registerFrozen(material.anchor).id,
                "sources" to record.graph.evidenceFor(node).map { sourceResult(sources.registerFrozen(it), null) })
        }
        "questions", "feedback" -> graphAnnotations(id, status, view == "feedback", limit, cursor)
        "materials" -> if (id != null) result { graphResult(inputs(), graph().repository.getRecord(id), checkSources = true) }
        else result {
            val start = pageStart(limit, cursor)
            val records = graph().repository.recordHeaders(query, start, limit)
            page(records.items.map {
                mapOf("id" to it.id, "title" to it.title, "revision" to it.revision, "parentId" to it.parentId)
            }, records.total, start)
        }
        else -> invalid("view", "view 为 materials、evidence（id 为图，query 为单个节点 ID）、questions 或 feedback")
    }

    @McpTool(name = "lessplain_graph_update")
    @McpDescription("修订图、在普通子图追加独立分组，或消费反馈。通过图答复时，一起提交原 questionId。")
    suspend fun update(
        @McpDescription("修订图的 ID。") id: String? = null,
        @McpDescription("修订图使用的当前版本。") expectedRevision: Int? = null,
        @McpDescription("修订后的完整图。概览节点的 change 保存 before 和 after。函数节点只锚定签名，调用或逻辑块节点锚定完整片段。") graph: GraphInput? = null,
        @McpDescription("只传普通子图新增的独立区域，必须有 clusters，不能连接旧节点。与 graph 互斥。") appendRegion: GraphInput? = null,
        @McpDescription("明确指定要消费的缺陷反馈 ID。") feedbackIds: List<String>? = null,
        @McpDescription("修订比较图时默认沿用原比较区间，其他图省略时记录当前工作区。") basis: BasisInput? = null,
        @McpDescription("通过修订解决的原问题 ID。须修改问题所属图或该入口已有的子图。") questionId: String? = null,
    ): McpToolCallResult {
        if (listOf(graph, appendRegion, feedbackIds).count { it != null } != 1) {
            return invalid("update", "每次指定 graph、appendRegion 或 feedbackIds 之一")
        }
        if (graph != null || appendRegion != null) {
            if (id.isNullOrBlank() || expectedRevision == null) return invalid("id", "修订图需要 id 和 expectedRevision")
            return revise(id, expectedRevision, graph ?: requireNotNull(appendRegion), basis, appendRegion != null, questionId)
        }
        if (basis != null) return invalid("basis", "只有修订图可指定版本")
        if (id != null || expectedRevision != null || questionId != null) return invalid("id", "消费反馈只使用反馈 ID")
        if (feedbackIds.isNullOrEmpty()) return invalid("feedbackIds", "至少指定一条反馈")
        return consumeFeedback(feedbackIds)
    }

    @McpTool(name = "lessplain_graph_delete")
    @McpDescription("按根图 ID 和当前版本删除该图、专属子图和问答。只在用户明确要求时调用。")
    suspend fun delete(id: String, expectedRevision: Int): McpToolCallResult = result {
        requireInputField(id.isNotBlank() && expectedRevision > 0, "INVALID_INPUT", "id", "需要根图 ID 和当前版本")
        try {
            graph().deleteFromTool(id, expectedRevision)
        } catch (conflict: UnderstandingRevisionConflict) {
            throw GraphInputProblem("REVISION_CONFLICT", "expectedRevision", "图已更新", conflict.currentRevision)
        }
        mapOf("id" to id, "deleted" to true)
    }

    private suspend fun revise(id: String, expectedRevision: Int, graph: GraphInput, basis: BasisInput?, append: Boolean,
        questionId: String?,
    ): McpToolCallResult =
        result {
        val inputs = inputs(); val graphs = graph()
        val repository = graphs.repository
        val request = sha256(gson.toJson(listOf(if (append) "graph_append" else "graph_revise", id, expectedRevision, graph) +
            listOfNotNull(basis, questionId)))
        val record = repository.replayGraphRequest(request) ?: run {
            val baseline = repository.getRecordVersion(id, expectedRevision) ?: repository.getRecord(id)
            if (append) {
                requireInputField(baseline.expandFrom != null && graph.clusters.isNotEmpty(), "INVALID_INPUT",
                    "appendRegion", "请选择普通子图，并为新增内容提供独立分组")
            }
            val value = graph.toUnderstanding(inputs::anchor)
            val comparison = baseline.basis?.takeIf { it.kind == "comparison" }
            val analysis = basis ?: comparison?.let { BasisInput(it.kind, base = it.base, head = it.head) }
            try {
                graphs.core.revise(UNDERSTANDING_SCHEMA_REVISION, request, baseline.question, value, id, expectedRevision, ClusterUpdate.Replace(value.clusters),
                     sampleBasis(inputs.project, analysis), appendRegion = append, resolvesQuestionId = questionId)
            } catch (conflict: UnderstandingRevisionConflict) {
                throw GraphInputProblem("REVISION_CONFLICT", "expectedRevision", "图已更新", conflict.currentRevision)
            }
        }
        graphs.resultSaved(recordId = record.id, questionId = questionId ?: record.questionId, revision = record.revision)
        graphResult(inputs, record)
    }
}
