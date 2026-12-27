package com.lessplain.ide.source.anchor

import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.psi.PsiDocumentManager
import com.lessplain.model.SourceAnchor
import com.lessplain.model.UnderstandingGraph
import com.lessplain.model.UnderstandingInputException
import com.lessplain.model.graph.mapAnchors
import com.lessplain.model.validate
import java.nio.file.Path

/** 同一次读操作捕获的源码文本与符号查询，只在准备阶段使用。 */
internal class AnchorSourceSnapshot(content: String, val symbolAt: (Int) -> String?) {
    val text = SourceTextSnapshot(content.replace("\r\n", "\n"))
}

/** 不使用行号或符号回退修复新图；有任何错误就保留原存储和注释。 */
internal fun validateGraphAnchors(
    graph: UnderstandingGraph,
    snapshotFor: (String) -> AnchorSourceSnapshot?,
): UnderstandingGraph {
    val snapshots = mutableMapOf<String, AnchorSourceSnapshot?>()
    return validateResolvedAnchors(graph) { anchor ->
        if (!snapshots.containsKey(anchor.path)) snapshots[anchor.path] = snapshotFor(anchor.path)
        snapshots[anchor.path] ?: throw UnderstandingInputException("文件不存在或无法读取当前文档")
    }
}

/** 比较图同一路径可同时引用两个版本，先由调用方选定版本，再统一检查上下文和焦点。 */
internal fun validateResolvedAnchors(
    graph: UnderstandingGraph,
    snapshotFor: (SourceAnchor) -> AnchorSourceSnapshot,
): UnderstandingGraph {
    val errors = mutableListOf<String>()
    val evidenceIds = graph.evidence.mapTo(hashSetOf()) { it.id }
    graph.nodes.filter { it.kind != "placeholder" && it.kind != "concept" && it.anchor == null &&
        it.evidenceIds.none(evidenceIds::contains) }.forEach {
        errors += "nodes[" + it.id + "]：缺少可定位的锚点或证据"
    }
    val prepared = graph.mapAnchors { reference, anchor ->
        try {
            // 缺省版本仅用于提交草稿；先检查路径，再访问项目文件。
            anchor.copy(version = anchor.version.ifEmpty { "pending" }).validate()
            val snapshot = snapshotFor(anchor)
            val content = snapshot.text.content
            val text = anchor.text.replace("\r\n", "\n")
            val offset = content.indexOf(text)
            if (offset < 0) throw UnderstandingInputException("源码片段已变化或不存在")
            if (content.indexOf(text, offset + 1) >= 0) throw UnderstandingInputException("源码片段不唯一")
            val focusStart = anchor.focusStart?.let { anchor.text.take(it).replace("\r\n", "\n").length }
            val focusEnd = anchor.focusEnd?.let { anchor.text.take(it).replace("\r\n", "\n").length }
            val focusedText = text.substring(focusStart ?: 0, focusEnd ?: text.length)
            val symbolOffset = offset + (focusStart ?: 0) + focusedText.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)
            if (anchor.symbol != null && !symbolMatches(anchor.symbol, snapshot.symbolAt(symbolOffset))) {
                throw UnderstandingInputException("源码片段所属符号不匹配")
            }
            if (anchor.version.isNotEmpty() && !snapshot.text.matchesVersion(anchor.version)) {
                throw UnderstandingInputException("文件版本已变化，请重新核实源码")
            }
            anchor.copy(text = text, version = snapshot.text.version, lineHint = snapshot.text.lineNumber(offset),
                focusStart = focusStart, focusEnd = focusEnd)
        } catch (failure: IllegalArgumentException) {
            errors += reference + "（" + anchor.path + "）：" + failure.message
            anchor
        }
    }
    if (errors.isNotEmpty()) throw UnderstandingInputException("锚点校验失败：\n" + errors.joinToString("\n"))
    return prepared
}

/** 在同一次读操作中校验整张图，包含 IDE 尚未保存的编辑内容。 */
internal fun prepareGraphAnchors(project: Project, graph: UnderstandingGraph): UnderstandingGraph {
    return commitSourceDocuments(project) {
        val root = Path.of(project.basePath ?: throw UnderstandingInputException("没有项目目录"))
            .toAbsolutePath().normalize()
        validateGraphAnchors(graph) { relative ->
            val path = root.resolve(relative).normalize()
            if (!path.startsWith(root)) return@validateGraphAnchors null
            val file = LocalFileSystem.getInstance().findFileByNioFile(path) ?: return@validateGraphAnchors null
            val document = FileDocumentManager.getInstance().getDocument(file) ?: return@validateGraphAnchors null
            val psi = PsiDocumentManager.getInstance(project).getPsiFile(document)
            AnchorSourceSnapshot(document.text) { offset -> symbolPathAt(psi?.findElementAt(offset)) }
        }
    }
}
