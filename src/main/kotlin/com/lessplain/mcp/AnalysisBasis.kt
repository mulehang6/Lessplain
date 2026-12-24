package com.lessplain.mcp

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.Project
import com.lessplain.core.background.cancellationAwareResult
import com.lessplain.explore.changes.RevisionDiff
import com.lessplain.model.GraphBasis
import java.nio.file.Path
import kotlinx.serialization.Serializable

@Serializable
data class BasisInput(val kind: String, val commit: String? = null, val base: String? = null, val head: String? = null)

/** 仅在一次新写入前采样。读取旧图与重放请求不访问 Git。 */
internal fun sampleBasis(project: Project, input: BasisInput?): GraphBasis {
    val root = Path.of(requireNotNull(project.basePath))
    return sampleBasis(root, input) {
        ApplicationManager.getApplication().runReadAction<Boolean> {
            val manager = FileDocumentManager.getInstance()
            manager.unsavedDocuments.any { doc ->
                manager.getFile(doc)?.let { it.isInLocalFileSystem && it.toNioPath().startsWith(root) } == true
            }
        }
    }
}

internal fun sampleBasis(root: Path, input: BasisInput?, edited: () -> Boolean = { false }): GraphBasis {
    val git = RevisionDiff(root)
    fun commit(id: String?): String {
        requireInputField(id != null && id.matches(Regex("[0-9a-f]{40}([0-9a-f]{24})?")) &&
            cancellationAwareResult { git.resolve(id) }.getOrNull() == id, "INVALID_INPUT", "basis", "请使用本仓库的完整提交 ID")
        return requireNotNull(id)
    }
    if (input == null) {
        val head = cancellationAwareResult { git.resolve("HEAD") }.getOrNull()
        val dirty = head?.let { cancellationAwareResult { edited() || git.dirty() }.getOrNull() }
        return GraphBasis("workspace", System.currentTimeMillis(), head, dirty = dirty)
    }
    return when {
        input.kind == "commit" && input.base == null && input.head == null ->
            GraphBasis(input.kind, System.currentTimeMillis(), commit(input.commit))
        input.kind == "comparison" && input.commit == null ->
            GraphBasis(input.kind, System.currentTimeMillis(), base = commit(input.base), head = commit(input.head))
        else -> throw GraphInputProblem("INVALID_INPUT", "basis", "指定 commit 或 comparison 的完整版本")
    }
}
