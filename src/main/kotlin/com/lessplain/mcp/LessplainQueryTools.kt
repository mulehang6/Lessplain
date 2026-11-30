package com.lessplain.mcp

import com.intellij.mcpserver.McpToolCallResult
import com.intellij.mcpserver.annotations.McpDescription
import com.intellij.mcpserver.annotations.McpTool
import com.lessplain.model.UnderstandingInputException
import com.lessplain.storage.GraphReferenceTarget
import com.lessplain.storage.MaterialReference
import com.lessplain.storage.TutorialReferenceKind
import com.lessplain.storage.TutorialReferenceTarget
import com.lessplain.storage.addMaterialReference
import com.lessplain.tutorial.*
import com.lessplain.tutorial.markdown.sourceIds
import com.lessplain.tutorial.reading.ReaderPreferencesStore
import com.lessplain.tutorial.reading.referenceTitle

class LessplainQueryTools : LessplainToolsSupport() {
    @McpTool(name = "lessplain_context")
    @McpDescription("传 question 冻结当前选区或图节点，或传 contextId 读回既有冻结来源。")
    suspend fun context(
        @McpDescription("围绕当前来源要解决的用户问题。") question: String? = null,
        @McpDescription("既有的上下文 ID。") contextId: String? = null,
    ): McpToolCallResult = durableResult {
        tutorialRequire((question == null) != (contextId == null), "INVALID_INPUT", "context", "仅指定 question 或 contextId 之一")
        val service = tutorial()
        val context = if (contextId == null) service.capture(requireNotNull(question)) else {
            try { service.store.context(contextId) }
            catch (_: TutorialProblem) { importContext(service, graph().core.context(contextId)) }
        }
        mapOf(
            "contextId" to context.id,
            "sourceId" to context.sourceIds.singleOrNull(),
            "context" to context,
            "sources" to context.sourceIds.map(service.store::source),
            "graphContext" to context.graphContextToken?.let { graph().core.context(it) },
            "readerPreferences" to edt { ReaderPreferencesStore(service.project).snapshot() },
        )
    }

    @McpTool(name = "lessplain_source_resolve")
    @McpDescription("用项目相对路径、唯一定位上下文及关注原文创建可复用的源码引用。")
    suspend fun source(
        @McpDescription("相对于项目根目录的源码文件路径。") path: String,
        @McpDescription("在源码文档内唯一出现的连续原文。") context: String,
        @McpDescription("在 context 内唯一出现的关注原文。") focus: String,
    ): McpToolCallResult = durableResult {
        val service = tutorial()
        val source = edt { service.sources.resolve(path, context, focus) }
        mapOf("sourceId" to source.id, "source" to source)
    }

    @McpTool(name = "lessplain_link")
    @McpDescription("为节点绑定一套完整讲解：单篇用 tutorialId，拆成多篇时用 folderPath 绑定专属目录。两者二选一。stepId 仅可用于文件内的显式步骤引用。")
    suspend fun link(
        @McpDescription("现有理解图 ID。") graphId: String,
        @McpDescription("现有教程 ID。与 folderPath 二选一。") tutorialId: String? = null,
        @McpDescription("图节点 ID。省略则关联整张图。") nodeId: String? = null,
        @McpDescription("教程步骤 ID。省略则关联整篇教程。") stepId: String? = null,
        @McpDescription("现有教程目录的完整路径，从外到内；目录绑定不可传 stepId。") folderPath: List<String>? = null,
    ): McpToolCallResult = result {
        tutorialRequire(graphId.isNotBlank(), "INVALID_INPUT", "graphId", "需要图 ID")
        tutorialRequire((tutorialId != null) != (folderPath != null), "INVALID_INPUT", "tutorialId", "tutorialId 与 folderPath 必须二选一")
        tutorialRequire(nodeId == null || nodeId.isNotBlank(), "INVALID_INPUT", "nodeId", "节点 ID 不能为空")
        tutorialRequire(stepId == null || stepId.isNotBlank(), "INVALID_INPUT", "stepId", "步骤 ID 不能为空")
        val tutorials = tutorial()
        val target = if (folderPath != null) {
            tutorialRequire(stepId == null && folderPath.isNotEmpty() && folderPath.none(String::isBlank),
                "INVALID_INPUT", "folderPath", "需要完整目录路径，目录绑定不可传 stepId")
            val folder = edt { tutorials.catalog.folderAt(folderPath) }
                ?: throw TutorialProblem("NOT_FOUND", "folderPath", "教程目录不存在")
            TutorialReferenceTarget(TutorialReferenceKind.FOLDER, folder.id)
        } else {
            val id = requireNotNull(tutorialId)
            tutorialRequire(id.isNotBlank(), "INVALID_INPUT", "tutorialId", "需要教程 ID")
            tutorials.store.record(id)
            tutorialRequire(!tutorials.store.isUnavailable(id), "DELETING", "tutorialId", "教程正在删除")
            TutorialReferenceTarget(if (stepId == null) TutorialReferenceKind.FILE else TutorialReferenceKind.STEP, id, stepId.orEmpty())
        }
        if (stepId != null) {
            tutorialRequire(edt { tutorials.referenceTitle(target) != null }, "NOT_FOUND", "stepId", "教程步骤不存在")
        }
        val graphs = graph()
        try {
            graphs.repository.addMaterialReference(MaterialReference(GraphReferenceTarget(graphId, nodeId), target))
        } catch (failure: UnderstandingInputException) {
            throw TutorialProblem("NOT_FOUND", if (nodeId == null) "graphId" else "nodeId", failure.message.orEmpty())
        }
        graphs.notifyChanged()
        if (folderPath == null) mapOf("graphId" to graphId, "tutorialId" to tutorialId, "nodeId" to nodeId, "stepId" to stepId)
        else mapOf("graphId" to graphId, "nodeId" to nodeId, "folderPath" to folderPath, "folderId" to target.id)
    }
}
