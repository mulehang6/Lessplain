package com.lessplain.mcp

import com.intellij.mcpserver.annotations.McpDescription
import com.intellij.mcpserver.annotations.McpTool
import com.lessplain.model.UNDERSTANDING_SCHEMA_REVISION
import com.lessplain.model.UnderstandingRevisionConflict
import com.lessplain.model.ClusterUpdate
import com.lessplain.storage.getRecordVersion
import com.lessplain.storage.sha256
import com.lessplain.tutorial.*
import com.intellij.mcpserver.McpToolCallResult

class LessplainMaterialTools : LessplainToolsSupport() {
    @McpTool(name = "lessplain_graph_create")
    @McpDescription("创建理解图，省略 parentId 为根图。保留现有关系语义和证据要求；sourceId 从冻结上下文或 source_resolve 获取；不传坐标。")
    suspend fun graphCreate(
        @McpDescription("冻结上下文的 contextId。") contextId: String,
        @McpDescription("显示在图和历史记录中的标题。") title: String,
        @McpDescription("完整的节点、关系及可选证据和分组。") graph: TutorialGraph,
        @McpDescription("父理解图 ID，省略时创建根图。") parentId: String? = null,
    ): McpToolCallResult = writeResult("graph_create", listOf(contextId, title, graph, parentId), useTutorialReceipt = false) {
        val tutorials = tutorial(); val graphs = graph()
        val request = sha256(gson.toJson(listOf("graph_create", contextId, title, graph, parentId)))
        val record = graphs.repository.replayGraphRequest(request) ?: run {
            graph.nodes.mapNotNull { it.tutorialId }.distinct().forEach(tutorials.store::record)
            val context = try { tutorials.store.context(contextId) } catch (_: TutorialProblem) { importContext(tutorials, graphs.core.context(contextId)) }
            graphs.core.present(UNDERSTANDING_SCHEMA_REVISION, request, context.question.ifBlank { title }, graph.toUnderstanding(tutorials.sources::anchor),
                if (parentId == null) "root" else "explicit", context.graphContextToken, parentId = parentId, displayTitle = title)
        }
        graphs.resultSaved(recordId = record.id, questionId = record.questionId, revision = record.revision)
        graphResult(tutorials, record)
    }

    @McpTool(name = "lessplain_graph_revise")
    @McpDescription("修订理解图。保留节点与连线 ID、顺序、端点和关系类型；不改变原问题、归属或批注。")
    suspend fun graphRevise(
        @McpDescription("需要修订的理解图 ID。") id: String,
        @McpDescription("读取图时返回的 revision。") expectedRevision: Int,
        @McpDescription("修订后的完整图，节点和关系的 ID 与顺序须保留。") graph: TutorialGraph,
    ): McpToolCallResult = writeResult("graph_revise", listOf(id, expectedRevision, graph), useTutorialReceipt = false) {
        val tutorials = tutorial(); val graphs = graph()
        val repository = graphs.repository
        val request = sha256(gson.toJson(listOf("graph_revise", id, expectedRevision, graph)))
        val record = repository.replayGraphRequest(request) ?: run {
            graph.nodes.mapNotNull { it.tutorialId }.distinct().forEach(tutorials.store::record)
            val baseline = repository.getRecordVersion(id, expectedRevision) ?: repository.getRecord(id)
            val previousTutorials = baseline.graph.nodes.associate { it.id to it.tutorialId }
            val value = graph.copy(nodes = graph.nodes.map { node ->
                node.copy(tutorialId = node.tutorialId ?: previousTutorials[node.id])
            }).toUnderstanding(tutorials.sources::anchor)
            try {
                graphs.core.revise(UNDERSTANDING_SCHEMA_REVISION, request, baseline.question, value, id, expectedRevision, ClusterUpdate.Replace(value.clusters))
            } catch (conflict: UnderstandingRevisionConflict) {
                throw TutorialProblem("REVISION_CONFLICT", "expectedRevision", "图已更新", conflict.currentRevision)
            }
        }
        graphs.resultSaved(recordId = record.id, questionId = record.questionId, revision = record.revision)
        graphResult(tutorials, record)
    }

    @McpTool(name = "lessplain_tutorial_create")
    @McpDescription("原子校验并创建 Markdown 教程及全部插图/教学模拟。资源引用使用 lessplain://diagram/id、lessplain://simulation/id；源码链接使用 lessplain://source/sourceId。")
    suspend fun tutorialCreate(
        @McpDescription("冻结上下文的 contextId。") contextId: String,
        @McpDescription("教程标题。") title: String,
        @McpDescription("完整的 Markdown 正文。") markdown: String,
        @McpDescription("正文引用的插图。") diagrams: List<TutorialDiagram> = emptyList(),
        @McpDescription("正文引用的预设教学模拟。") simulations: List<TutorialSimulation> = emptyList(),
        @McpDescription("首次放置的目录名称，从外到内，留空使用默认目录。") folderPath: List<String> = emptyList(),
    ): McpToolCallResult = writeResult("tutorial_create",
        listOf(contextId, title, markdown, diagrams, simulations).let { if (folderPath.isEmpty()) it else it + listOf(folderPath) }) { requestKey ->
        tutorialRequire(folderPath.all { it.isNotBlank() }, "EMPTY_TITLE", "folderPath", "目录名称不能为空")
        val service = tutorial()
        val record = service.create(contextId, title, markdown, TutorialResourceState(diagrams, simulations), requestKey)
        edt { service.catalog.placeNew(record.id, record.title, folderPath); service.changed(record.id) }
        mapOf("tutorial" to record, "resources" to service.store.resource(record.id))
    }

    @McpTool(name = "lessplain_tutorial_edit")
    @McpDescription("按唯一原文定点修改教程。每个 find 必须恰好匹配一次；expectedRevision 仅防止并发丢写，允许修改用户编辑的正文。")
    suspend fun tutorialEdit(
        @McpDescription("需要修改的教程 ID。") id: String,
        @McpDescription("读取教程时返回的 revision。") expectedRevision: Int,
        @McpDescription("按顺序执行的定点替换，每项包含唯一的 find 和替换文本 replace。") edits: List<TutorialEdit>,
    ): McpToolCallResult = writeResult("tutorial_edit", listOf(id, expectedRevision, edits), targetId = id) { tutorial().edit(id, expectedRevision, edits) }

    @McpTool(name = "lessplain_diagram_save")
    @McpDescription("新增或完整更新教程插图。新增 expectedRevision=0；更新使用当前版本。按节点 ID 保留人工位置。")
    suspend fun diagramSave(
        @McpDescription("插图所属教程的 ID。") tutorialId: String,
        @McpDescription("教程内的插图资源 ID。") id: String,
        @McpDescription("已有插图的 revision，新增传 0。") expectedRevision: Int,
        @McpDescription("插图的完整节点和关系，可附证据和分组。") graph: TutorialGraph,
    ): McpToolCallResult = writeResult("diagram_save", listOf(tutorialId, id, expectedRevision, graph), targetId = tutorialId) { key ->
        val service = tutorial()
        graph.sourceIds().forEach(service.store::source)
        service.store.saveDiagram(tutorialId, TutorialDiagram(id, graph), expectedRevision, key).also { service.changed(tutorialId) }
    }

    @McpTool(name = "lessplain_simulation_save")
    @McpDescription("新增或整体替换预设教学模拟。每步 highlightLines 从1开始，stdout 为本步新增输出。没有真实执行。更新资源后重置播放。")
    suspend fun simulationSave(
        @McpDescription("模拟所属教程的 ID。") tutorialId: String,
        @McpDescription("教程内的模拟资源 ID。") id: String,
        @McpDescription("已有模拟的 revision，新增传 0。") expectedRevision: Int,
        @McpDescription("示例代码的语言，如 kotlin。") language: String,
        @McpDescription("供演示和高亮的完整示例代码。") code: String,
        @McpDescription("预设情境及其有序步骤。") scenarios: List<SimulationScenario>,
    ): McpToolCallResult = writeResult("simulation_save", listOf(tutorialId, id, expectedRevision, language, code, scenarios), targetId = tutorialId) { key ->
        val service = tutorial()
        service.store.saveSimulation(tutorialId, TutorialSimulation(id, language, code, scenarios), expectedRevision, key).also { service.changed(tutorialId) }
    }
}
