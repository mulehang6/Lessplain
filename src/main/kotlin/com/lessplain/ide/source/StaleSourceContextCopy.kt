package com.lessplain.ide.source

import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.psi.PsiDocumentManager
import com.lessplain.core.graph.SourceNode
import com.lessplain.ide.UnderstandingService
import com.lessplain.model.SourceAnchor
import com.lessplain.model.sourceAnchor
import com.lessplain.tutorial.TutorialService
import java.awt.datatransfer.StringSelection
import java.nio.file.Path

internal data class StaleSourceContext(
    val materialId: String,
    val revision: Int,
    val location: String,
    val anchor: SourceAnchor,
    val updateTool: String,
)

internal fun SourceNode.sourceAnchor(): SourceAnchor? {
    val node = record.graph.nodes.firstOrNull { it.id == nodeId } ?: return null
    return record.graph.sourceAnchor(node)
}

internal fun UnderstandingService.copyStaleSource(source: SourceNode) {
    val anchor = source.sourceAnchor() ?: return
    copyStaleSource(StaleSourceContext(source.record.id, source.record.revision, "节点 ID：${source.nodeId}", anchor, "lessplain_graph_update"))
}

internal fun TutorialService.copyStaleSource(id: String, stepId: String, sourceId: String) {
    val record = store.record(id)
    project.getService(UnderstandingService::class.java).copyStaleSource(
        StaleSourceContext(id, record.revision, "步骤 ID：$stepId\n源码 ID：$sourceId", sources.anchor(sourceId), "lessplain_tutorial_update"),
    )
}

private fun UnderstandingService.copyStaleSource(context: StaleSourceContext) {
    readBackground({ commitSourceDocuments(project) { staleSourceText(project, context) } }) { result ->
        result.onSuccess { text ->
            com.lessplain.core.cancellationAwareResult {
                CopyPasteManager.getInstance().setContents(StringSelection(text))
            }.onSuccess { contentActions.notifyQuestionCopy("已复制更新上下文，可交给 Agent 调用 ${context.updateTool}", false) }
                .onFailure { contentActions.notifyQuestionCopy(it.message ?: "无法写入剪贴板", true) }
        }.onFailure { contentActions.notifyQuestionCopy(it.message ?: "无法读取当前源码", true) }
    }
}

private fun staleSourceText(project: Project, context: StaleSourceContext): String {
    val root = Path.of(requireNotNull(project.basePath)).toRealPath()
    val target = root.resolve(context.anchor.path).normalize()
    val file = if (target.startsWith(root)) {
        val real = try { target.toRealPath() } catch (_: java.io.IOException) { null }
        real?.takeIf { it.startsWith(root) }?.let { LocalFileSystem.getInstance().findFileByNioFile(it) }
    } else null
    val document = file?.let(FileDocumentManager.getInstance()::getDocument)
    val code = document?.let { doc ->
        val psi = PsiDocumentManager.getInstance(project).getPsiFile(doc)
        val function = context.anchor.symbol?.let { functionRangesForSymbol(psi, it).singleOrNull() }
        function?.let(doc::getText) ?: currentSourceExcerpt(doc.text, context.anchor)
    }
    return formatStaleSourceContext(context, code)
}

internal fun currentSourceExcerpt(text: String, anchor: SourceAnchor): String {
    val lines = text.lines()
    val nearby = anchor.focusedText.lineSequence().map(String::trim).filter { it.length >= 4 }
        .firstNotNullOfOrNull { old ->
            val offset = text.indexOf(old)
            if (offset >= 0 && text.indexOf(old, offset + old.length) < 0) text.take(offset).count { it == '\n' } else null
        }
    val line = (nearby ?: anchor.lineHint?.minus(1) ?: 0).coerceIn(lines.indices)
    val start = (line - 8).coerceAtLeast(0)
    return "第 ${start + 1} 行起\n" + lines.subList(start, (line + 13).coerceAtMost(lines.size)).joinToString("\n")
}

internal fun formatStaleSourceContext(context: StaleSourceContext, current: String?): String = buildString {
    appendLine("请用 lessplain_source_resolve 核对当前源码，然后用 ${context.updateTool} 局部修订此锚点。")
    appendLine("材料 ID：${context.materialId}")
    appendLine("版本：${context.revision}")
    appendLine(context.location)
    appendLine("路径：${context.anchor.path}")
    context.anchor.symbol?.let { appendLine("旧符号：$it") }
    context.anchor.lineHint?.let { appendLine("旧行号：$it") }
    appendLine("旧源码版本：${context.anchor.version}")
    appendLine("旧上下文\n${context.anchor.text}")
    appendLine("旧关注范围\n${context.anchor.focusedText}")
    appendLine("当前源码\n${current ?: "项目内的源码文件已不可读，请核对文件是否移动或删除。"}")
}
