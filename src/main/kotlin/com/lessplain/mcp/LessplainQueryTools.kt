package com.lessplain.mcp

import com.intellij.mcpserver.McpToolCallResult
import com.intellij.mcpserver.annotations.McpDescription
import com.intellij.mcpserver.annotations.McpTool

class LessplainQueryTools : LessplainToolsSupport() {
    @McpTool(name = "lessplain_context")
    @McpDescription("传 question 冻结当前选区或图节点，或传 contextId 读回既有冻结来源。")
    suspend fun context(
        @McpDescription("围绕当前来源要解决的用户问题。") question: String? = null,
        @McpDescription("既有的上下文 ID。") contextId: String? = null,
    ): McpToolCallResult = result {
        requireInputField((question == null) != (contextId == null), "INVALID_INPUT", "context", "仅指定 question 或 contextId 之一")
        val service = inputs()
        val context = if (contextId == null) service.capture(requireNotNull(question)) else {
            try { service.context(contextId) }
            catch (_: GraphInputProblem) { importContext(service, graph().core.context(contextId)) }
        }
        mapOf(
            "contextId" to context.id,
            "sourceId" to context.sourceIds.singleOrNull(),
            "context" to context,
            "sources" to context.sourceIds.map(service::source),
            "graphContext" to context.graphContextToken?.let { graph().core.context(it) },
        )
    }

    @McpTool(name = "lessplain_source_resolve")
    @McpDescription("用项目相对路径、唯一定位上下文及关注原文创建可复用的源码引用。")
    suspend fun source(
        @McpDescription("相对于项目根目录的源码文件路径。") path: String,
        @McpDescription("在源码文档内唯一出现的连续原文。") context: String,
        @McpDescription("在 context 内唯一出现的关注原文。") focus: String,
        @McpDescription("语义 Diff 传基准或目标的完整 Git 提交 ID，省略时读取当前文档。") commit: String? = null,
    ): McpToolCallResult = result {
        val service = inputs()
        val source = service.resolve(path, context, focus, commit)
        mapOf("sourceId" to source.id, "source" to source)
    }
}
