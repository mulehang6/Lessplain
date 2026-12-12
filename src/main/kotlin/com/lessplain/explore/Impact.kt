package com.lessplain.explore

import com.intellij.diff.DiffContentFactory
import com.intellij.diff.DiffManager
import com.intellij.diff.requests.SimpleDiffRequest
import com.intellij.diff.util.DiffUserDataKeys
import com.intellij.diff.util.Side
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileTypes.FileTypeManager
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Pair
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.psi.*
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.searches.ReferencesSearch
import com.lessplain.ide.source.commitSourceDocuments
import com.lessplain.ide.source.symbolPathAt
import com.lessplain.storage.sha256
import java.nio.file.Path

/** 返回动作携带选中片段的绑定，不依据当前 HEAD 重新推测。 */
internal fun showNativeDiff(project: Project, change: Change, targets: Map<String, String>, jump: (String) -> Unit) {
    DiffManager.getInstance().showDiff(project, nativeRequest(project, change, targets, jump))
}

internal fun nativeRequest(
    project: Project, change: Change, targets: Map<String, String>, jump: (String) -> Unit,
): SimpleDiffRequest {
    val file = change.file
    val type = FileTypeManager.getInstance().getFileTypeByFileName(file.path)
    val factory = DiffContentFactory.getInstance()
    val request = SimpleDiffRequest(file.path, factory.create(project, file.before, type),
        factory.create(project, file.after, type), file.versions.base, file.versions.head)
    val h = change.hunk
    request.putUserData(DiffUserDataKeys.SCROLL_TO_LINE, if (h.added > 0) Pair.create(Side.RIGHT, h.new - 1)
        else Pair.create(Side.LEFT, h.old - 1))
    request.putUserData(DiffUserDataKeys.CONTEXT_ACTIONS, targets.map { (node, label) ->
        object : DumbAwareAction("返回图 · $label") {
            override fun actionPerformed(e: AnActionEvent) = jump(node)
        }
    })
    return request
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
