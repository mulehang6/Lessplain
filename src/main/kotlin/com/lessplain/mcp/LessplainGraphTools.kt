package com.lessplain.mcp

import com.intellij.mcpserver.McpToolCallResult
import com.intellij.mcpserver.annotations.McpDescription
import com.intellij.mcpserver.annotations.McpTool
import com.lessplain.model.*
import com.lessplain.model.UNDERSTANDING_SCHEMA_REVISION
import com.lessplain.model.UnderstandingRevisionConflict
import com.lessplain.storage.getRecordVersion
import com.lessplain.storage.recordsPage
import com.lessplain.storage.sha256
import com.lessplain.tutorial.*
import com.lessplain.tutorial.editor.toUnderstanding

class LessplainGraphTools : LessplainAnnotationSupport() {
    @McpTool(name = "lessplain_graph_create")
    @McpDescription("创建理解图，省略 parentId 为根图。函数节点的 sourceId 只关注函数签名；调用与逻辑块节点关注完整片段。使用 source_resolve 取引用，同文件重名时扩大 context 消歧，focus 保持签名。")
    suspend fun graphCreate(
        @McpDescription("冻结上下文的 contextId。") contextId: String,
        @McpDescription("显示在图和历史记录中的标题。") title: String,
        @McpDescription("完整的节点、关系及可选证据和分组。") graph: TutorialGraph,
        @McpDescription("父理解图 ID，省略时创建根图。") parentId: String? = null,
    ): McpToolCallResult = durableResult {
        val tutorials = tutorial(); val graphs = graph()
        val request = sha256(gson.toJson(listOf("graph_create", contextId, title, graph, parentId)))
        val record = graphs.repository.replayGraphRequest(request) ?: run {
            val context = try { tutorials.store.context(contextId) } catch (_: TutorialProblem) { importContext(tutorials, graphs.core.context(contextId)) }
            graphs.core.present(UNDERSTANDING_SCHEMA_REVISION, request, context.question.ifBlank { title }, graph.toUnderstanding(tutorials.sources::anchor),
                if (parentId == null) "root" else "explicit", context.graphContextToken, parentId = parentId, displayTitle = title)
        }
        graphs.resultSaved(recordId = record.id, questionId = record.questionId, revision = record.revision)
        graphResult(tutorials, record)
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
        "evidence" -> durableResult {
            val record = graph().repository.getRecord(requireNotNull(id))
            val node = record.graph.nodes.single { it.id == query }
            val material = requireNotNull(com.lessplain.explore.inspectMaterial(project(), record, node))
            require(material.reason == null) { material.state }
            val sources = tutorial().sources
            mapOf("citation" to material.citation, "label" to node.label, "state" to material.state,
                "sourceId" to sources.registerFrozen(material.anchor).id,
                "sources" to record.graph.evidenceFor(node).map { sourceResult(sources.registerFrozen(it), null) })
        }
        "questions", "feedback" -> graphAnnotations(id, status, view == "feedback", limit, cursor)
        "materials" -> if (id != null) durableResult { graphResult(tutorial(), graph().repository.getRecord(id), checkSources = true) }
        else result {
            val start = pageStart(limit, cursor)
            val records = graph().repository.recordsPage(query, start, limit)
            page(records.items.map {
                mapOf("id" to it.id, "title" to (it.displayTitle ?: it.question), "revision" to it.revision, "parentId" to it.parentId)
            }, records.total, start)
        }
        else -> invalid("view", "view 为 materials、evidence（id 为图，query 为单个节点 ID）、questions 或 feedback")
    }

    @McpTool(name = "lessplain_graph_update")
    @McpDescription("每次提交一项：修订图、回答图侧问题，或消费明确指定的反馈。修订保留节点和连线身份。")
    suspend fun update(
        @McpDescription("修订图的 ID。") id: String? = null,
        @McpDescription("修订图使用的当前版本。") expectedRevision: Int? = null,
        @McpDescription("修订后的完整图。函数节点只锚定签名，调用或逻辑块节点锚定完整片段。") graph: TutorialGraph? = null,
        @McpDescription("回答图侧问题，包含 questionId 和 markdown，可附 materialId。") answer: LessplainAnswerInput? = null,
        @McpDescription("明确指定要消费的缺陷反馈 ID。") feedbackIds: List<String>? = null,
    ): McpToolCallResult {
        if (listOf(graph, answer, feedbackIds).count { it != null } != 1) {
            return invalid("update", "每次指定 graph、answer 或 feedbackIds 之一")
        }
        if (graph != null) {
            if (id.isNullOrBlank() || expectedRevision == null) return invalid("id", "修订图需要 id 和 expectedRevision")
            return revise(id, expectedRevision, graph)
        }
        if (id != null || expectedRevision != null) return invalid("id", "答复和反馈只使用问题或反馈 ID")
        if (answer != null) return answerGraph(answer)
        if (feedbackIds.isNullOrEmpty()) return invalid("feedbackIds", "至少指定一条反馈")
        return consumeFeedback(feedbackIds)
    }

    @McpTool(name = "lessplain_graph_delete")
    @McpDescription("按根图 ID 和当前版本删除该图、专属子图和问答。只在用户明确要求时调用。")
    suspend fun delete(id: String, expectedRevision: Int): McpToolCallResult = result {
        tutorialRequire(id.isNotBlank() && expectedRevision > 0, "INVALID_INPUT", "id", "需要根图 ID 和当前版本")
        try {
            graph().deleteFromTool(id, expectedRevision)
        } catch (conflict: UnderstandingRevisionConflict) {
            throw TutorialProblem("REVISION_CONFLICT", "expectedRevision", "图已更新", conflict.currentRevision)
        }
        mapOf("id" to id, "deleted" to true)
    }

    private suspend fun revise(id: String, expectedRevision: Int, graph: TutorialGraph): McpToolCallResult =
        durableResult {
        val tutorials = tutorial(); val graphs = graph()
        val repository = graphs.repository
        val request = sha256(gson.toJson(listOf("graph_revise", id, expectedRevision, graph)))
        val record = repository.replayGraphRequest(request) ?: run {
            val baseline = repository.getRecordVersion(id, expectedRevision) ?: repository.getRecord(id)
            val value = graph.toUnderstanding(tutorials.sources::anchor)
            try {
                graphs.core.revise(UNDERSTANDING_SCHEMA_REVISION, request, baseline.question, value, id, expectedRevision, ClusterUpdate.Replace(value.clusters))
            } catch (conflict: UnderstandingRevisionConflict) {
                throw TutorialProblem("REVISION_CONFLICT", "expectedRevision", "图已更新", conflict.currentRevision)
            }
        }
        graphs.resultSaved(recordId = record.id, questionId = record.questionId, revision = record.revision)
        graphResult(tutorials, record)
    }
}
