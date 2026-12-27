package com.lessplain.explore.changes

import com.intellij.diff.DiffContentFactory
import com.intellij.diff.DiffManager
import com.intellij.diff.requests.SimpleDiffRequest
import com.intellij.diff.util.DiffUserDataKeys
import com.intellij.diff.util.Side
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.fileTypes.FileTypeManager
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Pair
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.psi.*
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.searches.ReferencesSearch
import com.lessplain.ide.source.anchor.commitSourceDocuments
import com.lessplain.ide.source.anchor.symbolPathAt
import com.lessplain.storage.sha256
import java.nio.file.Path

/** 返回动作携带选中片段的绑定，不依据当前 HEAD 重新推测。 */
internal fun showNativeDiff(
    project: Project, change: Change, targets: Map<String, String>, fragment: Boolean, jump: (String) -> Unit,
) {
    DiffManager.getInstance().showDiff(project, nativeRequest(project, change, targets, fragment, jump))
}

internal fun nativeRequest(
    project: Project, change: Change, targets: Map<String, String>, fragment: Boolean = false,
    jump: (String) -> Unit,
): SimpleDiffRequest {
    val file = change.file
    val part = if (fragment) change.excerpt() else null
    val request = snapshotRequest(project, file, if (fragment) "${change.location} · 所选改动块" else file.path, part)
    val h = change.hunk
    val side = if (h.added > 0) Side.RIGHT else Side.LEFT
    val position = part?.focusLine ?: (if (h.added > 0) h.new - 1 else h.old - 1)
    request.putUserData(DiffUserDataKeys.SCROLL_TO_LINE, Pair.create(side, position))
    request.putUserData(DiffUserDataKeys.CONTEXT_ACTIONS, targets.map { (node, label) ->
        object : DumbAwareAction("返回图 · $label") {
            override fun actionPerformed(e: AnActionEvent) = jump(node)
        }
    })
    return request
}

/** 语义讲解和变更审查使用相同的只读双文档，新增、删除也保留空白的另一侧。 */
internal fun snapshotRequest(
    project: Project, file: Snapshot, title: String = file.path, part: DiffExcerpt? = null,
): SimpleDiffRequest {
    val type = FileTypeManager.getInstance().getFileTypeByFileName(file.path)
    val factory = DiffContentFactory.getInstance()
    return SimpleDiffRequest(title,
        factory.create(project, part?.before ?: file.before, type),
        factory.create(project, part?.after ?: file.after, type),
        file.versions.base + (part?.let { " · 从第 ${it.oldStart} 行" } ?: ""),
        file.versions.head + (part?.let { " · 从第 ${it.newStart} 行" } ?: ""),
    ).apply { putUserData(DiffUserDataKeys.FORCE_READ_ONLY, true) }
}

internal data class Caller(
    val symbol: String,
    val path: String,
    val line: Int,
    val offset: Int,
    val version: String,
    val excerpt: String,
) {
    val label get() = "$symbol  ←  $path:$line"
}

internal fun uniqueCallers(values: Iterable<Caller>) = values.distinctBy { Triple(it.path, it.offset, it.symbol) }
    .sortedWith(compareBy(Caller::path, Caller::offset, Caller::symbol))

/** 只在 IDEA 当前文档和目标版本一致时查询，禁止把工作树的另一版本当成比较结果。 */
internal fun directCallers(project: Project, change: Change): List<Caller> = commitSourceDocuments(project) {
    require(change.hunk.added > 0) { "纯删除没有可在目标版查询的声明，请查看旧版 Diff" }
    val root = Path.of(requireNotNull(project.basePath)).toAbsolutePath().normalize()
    val file = LocalFileSystem.getInstance().findFileByNioFile(root.resolve(change.file.path))
    val doc = file?.let { FileDocumentManager.getInstance().getDocument(it) }
    require(doc != null && doc.text == change.file.after) { "工作区与目标提交不同，请切换到目标版本再查引用" }
    val psi = requireNotNull(PsiDocumentManager.getInstance(project).getPsiFile(doc)) { "语言未提供 PSI" }
    val symbols = linkedSetOf<PsiNameIdentifierOwner>()
    for (i in change.hunk.new - 1 until change.hunk.new - 1 + change.hunk.added) {
        val start = doc.getLineStartOffset(i)
        val text = doc.getText(TextRange(start, doc.getLineEndOffset(i)))
        val offset = text.indexOfFirst { !it.isWhitespace() }
        if (offset < 0) continue
        val leaf = psi.findElementAt(start + offset) ?: continue
        val symbol = generateSequence(leaf) { it.parent }.filterIsInstance<PsiNameIdentifierOwner>()
            .firstOrNull { it !is PsiFile && it.nameIdentifier != null }
        if (symbol != null) symbols += symbol
    }
    require(symbols.isNotEmpty()) { "没有唯一可查的声明，请在支持该语言的 IDE 中检查" }
    val versions = mutableMapOf<String, String>()
    val callers = mutableListOf<Caller>()
    for (symbol in symbols) {
        ReferencesSearch.search(symbol, GlobalSearchScope.projectScope(project)).forEach { ref ->
            val element = ref.element
            val source = element.containingFile?.virtualFile ?: return@forEach
            val path = source.toNioPath().normalize()
            if (!path.startsWith(root)) return@forEach
            val document = FileDocumentManager.getInstance().getDocument(source) ?: return@forEach
            val relative = root.relativize(path).toString().replace('\\', '/')
            val offset = element.textRange.startOffset + ref.rangeInElement.startOffset
            val index = document.getLineNumber(offset)
            val line = document.getText(TextRange(document.getLineStartOffset(index), document.getLineEndOffset(index)))
            callers += Caller(symbolPathAt(symbol) ?: symbol.name.orEmpty(), relative, index + 1, offset,
                versions.getOrPut(relative) { sha256(document.text) }, line.trim().take(280))
        }
    }
    uniqueCallers(callers)
}

/** 校验文档版本后才按引用偏移定位。同一行的多个调用各自保留光标位置。 */
internal fun callerLocation(project: Project, caller: Caller): () -> Unit = commitSourceDocuments(project) {
    val root = Path.of(requireNotNull(project.basePath)).toAbsolutePath().normalize()
    val path = root.resolve(caller.path).normalize()
    require(path.startsWith(root))
    val file = requireNotNull(LocalFileSystem.getInstance().findFileByNioFile(path)) { "引用文件已移走" }
    val doc = requireNotNull(FileDocumentManager.getInstance().getDocument(file)) { "无法读取引用文件" }
    require(caller.offset in 0 until doc.textLength && sha256(doc.text) == caller.version) {
        "引用位置已变化，请重新查引用"
    }
    val stamp = doc.modificationStamp
    val navigate: () -> Unit = {
        require(file.isValid && doc.modificationStamp == stamp) { "引用位置已变化，请重新查引用" }
        OpenFileDescriptor(project, file, caller.offset).navigate(true)
    }
    navigate
}
