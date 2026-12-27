package com.lessplain.core

import com.google.gson.Gson
import com.lessplain.core.navigation.StaticExplorer
import com.lessplain.model.EdgeQuestionSource
import com.lessplain.model.ExpansionRef
import com.lessplain.model.GraphBasis
import com.lessplain.model.SourceAnchor
import com.lessplain.model.UNDERSTANDING_SCHEMA_REVISION
import com.lessplain.model.UnderstandingContext
import com.lessplain.model.UnderstandingGraph
import com.lessplain.model.UnderstandingInputException
import com.lessplain.model.UnderstandingQuestion
import com.lessplain.model.UnderstandingRecord
import com.lessplain.model.graph.ClusterUpdate
import com.lessplain.model.requireInput
import com.lessplain.model.validate
import com.lessplain.storage.UnderstandingRepository
import com.lessplain.storage.newId
import com.lessplain.storage.questions.resolveGraphQuestion
import com.lessplain.storage.records.currentRecord
import com.lessplain.storage.records.readUnderstandingRecord
import com.lessplain.storage.records.reviseRecordGraph

class UnderstandingCore(
    private val repository: UnderstandingRepository,
    private val gson: Gson = Gson(),
    private val prepareGraph: (UnderstandingGraph) -> UnderstandingGraph = { it },
    private val prepareComparison: (UnderstandingGraph, GraphBasis) -> UnderstandingGraph = { graph, _ -> prepareGraph(graph) },
) {
    private fun prepare(graph: UnderstandingGraph, basis: GraphBasis?) =
        if (basis?.kind == "comparison") prepareComparison(graph, basis) else prepareGraph(graph)

    fun captureContext(
        recordId: String? = null,
        nodeId: String? = null,
        anchor: SourceAnchor? = null,
        staticPath: List<String> = emptyList(),
        detail: com.lessplain.model.DetailContext? = null,
        edgeId: String? = null,
        expectedRevision: Int? = null,
    ): UnderstandingContext {
        anchor?.validate()
        val record = recordId?.let(repository::getRecord)
        if (expectedRevision != null) {
            check(record?.revision == expectedRevision) { "来源记录已更新，请重新打开注释；输入已保留" }
        }
        requireInput(nodeId == null || edgeId == null, "注释只能属于一个节点或一条连线")
        if (nodeId != null) {
            requireInput(record != null && record.graph.nodes.any { it.id == nodeId }, "所选节点不属于理解记录")
        }
        val graph = record?.graph
        val edge = edgeId?.let { id ->
            requireNotNull(graph?.edges?.firstOrNull { it.id == id }) { "所选连线不属于理解记录" }
        }
        val normalizedPath = if (graph == null || (nodeId == null && edge == null)) emptyList() else {
            val routeEnd = graph.edges.firstOrNull { it.id == staticPath.lastOrNull() }?.to
            val explorer = StaticExplorer(graph, staticPath, routeEnd ?: nodeId ?: requireNotNull(edge).from)
            nodeId?.let(explorer::synchronizeNode)
            explorer.path
        }
        val edgeSource = if (graph == null || edge == null) null else EdgeQuestionSource(
            edge,
            graph.nodes.first { it.id == edge.from }.label,
            graph.nodes.first { it.id == edge.to }.label,
            graph.evidence.filter { it.id in edge.evidenceIds },
        )
        val context = UnderstandingContext(
            token = newId(),
            projectId = repository.projectId,
            recordId = recordId,
            recordRevision = record?.revision,
            nodeId = nodeId,
            anchor = anchor,
            staticPath = normalizedPath,
            createdAt = System.currentTimeMillis(),
            detail = detail,
            edgeSource = edgeSource,
        )
        repository.putContext(context)
        return context
    }

    fun context(token: String): UnderstandingContext = repository.getContext(token)

    /** 先保存问题，再复制交接载荷。 */
    fun prepareQuestion(text: String, contextToken: String): PreparedQuestion {
        val normalized = text.trim()
        requireInput(normalized.isNotEmpty(), "问题不能为空")
        val context = repository.getContext(contextToken)
        val question = UnderstandingQuestion(
            id = newId(),
            text = normalized,
            contextToken = contextToken,
            ownerRecordId = context.recordId,
            status = "pending",
            createdAt = System.currentTimeMillis(),
        )
        repository.saveQuestion(question)
        return PreparedQuestion(
            question = question,
            payload = gson.toJson(
                mapOf(
                    "questionId" to question.id,
                    "contextId" to contextToken,
                    "question" to question.text,
                ),
            ),
        )
    }

    fun present(
        schemaVersion: Int,
        requestId: String,
        question: String,
        graph: UnderstandingGraph,
        placement: String,
        contextToken: String? = null,
        questionId: String? = null,
        parentId: String? = null,
        displayTitle: String? = null,
        expandFrom: ExpansionRef? = null,
        basis: GraphBasis? = null,
        resolvesQuestionId: String? = null,
    ): UnderstandingRecord {
        validateVersion(schemaVersion)
        requireInput(question.isNotBlank(), "问题不能为空")
        requireInput(displayTitle == null || displayTitle.isNotBlank(), "标题不能为空")
        graph.validate(validateAnchors = false)
        requireInput(graph.nodes.any { it.kind != "placeholder" }, "回答必须包含实际图节点")
        val token = contextToken ?: questionId?.let {
            repository.requestContextToken(requestId) ?: repository.getQuestion(it).contextToken
        }
        requireInput((placement == "expand") == (expandFrom != null), "普通展开必须明确入口")
        requireInput(expandFrom == null || (parentId == null && questionId == null), "展开不能同时指定父图或问题")
        requireInput(resolvesQuestionId == null || (questionId == null && token != null && placement in setOf("root", "expand")),
            "回答问题需要其冻结上下文，图内问题需指定原入口")
        val payload = gson.toJson(listOf(schemaVersion, question.trim(), gson.toJsonTree(graph),
            placement, token, questionId, parentId, displayTitle?.trim()) +
            listOfNotNull(expandFrom, basis?.fixedInput(), resolvesQuestionId))
        val json = repository.requestPrepared(requestId, "present_understanding", payload, {
            val savedQuestion = questionId?.let(repository::getQuestion)
            val resolved = resolvesQuestionId?.let(repository::getQuestion)
            requireInput(savedQuestion?.status != "cancelled", "注释已取消，不能继续回答")
            requireInput(savedQuestion == null || savedQuestion.text == question.trim(), "questionId 与原问题不一致")
            requireInput(savedQuestion == null || placement == "child", "节点注释的回答必须作为子图保存")
            requireInput(savedQuestion == null || savedQuestion.contextToken == token, "questionId 与 contextToken 不一致")
            val context = token?.let(repository::getContext)
            val parent = expandFrom?.recordId ?: resolveParent(placement, parentId, context)
            requireInput(parent == null || expandFrom != null || graph.clusters.isEmpty(), "只有根理解图和普通子图可以提交 clusters")
            val preparedGraph = prepare(graph, basis).also { it.validate() }
            PresentPreparation(preparedGraph, savedQuestion, context, parent, resolved)
        }) { db, prepared ->
            val (preparedGraph, savedQuestion, context, parent, resolved) = prepared
            val effectiveQuestion = savedQuestion ?: if (placement == "child" && context?.recordId != null) {
                UnderstandingQuestion(
                    id = newId(),
                    text = question.trim(),
                    contextToken = requireNotNull(token),
                    ownerRecordId = context.recordId,
                    status = "pending",
                    createdAt = System.currentTimeMillis(),
                ).also { repository.insertQuestion(db, it) }
            } else null
            val record = UnderstandingRecord(
                id = newId(),
                revision = 1,
                parentId = parent,
                questionId = effectiveQuestion?.id,
                question = resolved?.text ?: question.trim(),
                answer = "",
                contextToken = token,
                graph = preparedGraph,
                createdAt = System.currentTimeMillis(),
                displayTitle = displayTitle?.trim(),
                expandFrom = expandFrom,
                basis = basis,
            )
            repository.insertRecord(db, record)
            resolved?.let { repository.resolveGraphQuestion(db, it, record, token) }
            gson.toJson(record)
        }
        return gson.readUnderstandingRecord(json)
    }

    fun revise(
        schemaVersion: Int,
        requestId: String,
        question: String,
        graph: UnderstandingGraph,
        recordId: String,
        expectedRevision: Int,
        clusterUpdate: ClusterUpdate = if (graph.clusters.isEmpty()) ClusterUpdate.Keep else ClusterUpdate.Replace(graph.clusters),
        basis: GraphBasis? = null,
        appendRegion: Boolean = false,
        resolvesQuestionId: String? = null,
    ): UnderstandingRecord {
        validateVersion(schemaVersion)
        requireInput(question.isNotBlank(), "问题不能为空")
        requireInput(recordId.isNotBlank() && expectedRevision > 0, "修订需要记录 ID 和预期版本")
        graph.validate(validateAnchors = false)
        requireInput(graph.nodes.any { it.kind != "placeholder" }, "回答必须包含实际图节点")
        val payload = gson.toJson(listOf(schemaVersion, question.trim(), gson.toJsonTree(graph), if (appendRegion) "append" else "revise",
            recordId, expectedRevision, clusterUpdate) + listOfNotNull(basis?.fixedInput(), resolvesQuestionId))
        val json = repository.requestPrepared(requestId, "present_understanding", payload, {
            resolvesQuestionId?.let(repository::getQuestion) to prepare(graph, basis).also { it.validate() }
        }) { db, (resolved, preparedGraph) ->
            val previous = resolved?.let { repository.currentRecord(db, recordId) }
            val revised = repository.reviseRecordGraph(db, recordId, expectedRevision, question.trim(), preparedGraph, clusterUpdate, basis, appendRegion)
            if (resolved != null) {
                requireInput(previous?.graph != revised.graph, "答复需要实际改动图内容")
                repository.resolveGraphQuestion(db, resolved, revised)
            }
            gson.toJson(revised)
        }
        return gson.readUnderstandingRecord(json)
    }

    private fun validateVersion(value: Int) {
        requireInput(value == UNDERSTANDING_SCHEMA_REVISION, "不支持的内部协议修订号：$value")
    }

    private fun resolveParent(placement: String, parentId: String?, context: UnderstandingContext?): String? = when (placement) {
        "root" -> {
            requireInput(parentId == null, "根记录不能指定 parentId")
            null
        }
        "child" -> {
            requireInput(parentId == null, "child 归属由固定来源决定")
            context?.recordId ?: throw UnderstandingInputException("没有来源记录，须明确选择 root 或 explicit")
        }
        "sibling" -> {
            requireInput(parentId == null, "sibling 归属由固定来源决定")
            val source = context?.recordId ?: throw UnderstandingInputException("没有来源记录")
            repository.getRecord(source).parentId
        }
        "explicit" -> {
            val requested = parentId ?: throw UnderstandingInputException("explicit 需要 parentId")
            repository.getRecord(requested)
            requested
        }
        else -> throw UnderstandingInputException("placement 无效")
    }
}

data class PreparedQuestion(val question: UnderstandingQuestion, val payload: String)

private fun GraphBasis.fixedInput() = if (kind == "workspace") null else copy(savedAt = 0, dirty = null)

private data class PresentPreparation(
    val graph: UnderstandingGraph,
    val question: UnderstandingQuestion?,
    val context: UnderstandingContext?,
    val parent: String?,
    val resolvedQuestion: UnderstandingQuestion?,
)
