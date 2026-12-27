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
    if (input == null) {
        val head = cancellationAwareResult { git.resolve("HEAD") }.getOrNull()
        val dirty = head?.let { cancellationAwareResult { edited() || git.dirty() }.getOrNull() }
        return GraphBasis("workspace", System.currentTimeMillis(), head, dirty = dirty)
    }
    return when {
        input.kind == "commit" && input.base == null && input.head == null ->
            GraphBasis(input.kind, System.currentTimeMillis(), git.requireCommit(input.commit, "basis"))
        input.kind == "comparison" && input.commit == null ->
            GraphBasis(input.kind, System.currentTimeMillis(),
                base = git.requireCommit(input.base, "basis"), head = git.requireCommit(input.head, "basis"))
        else -> throw GraphInputProblem("INVALID_INPUT", "basis", "指定 commit 或 comparison 的完整版本")
    }
}

/** 图的版本依据和单次取证使用相同的提交校验，保留各自的输入字段名。 */
internal fun RevisionDiff.requireCommit(id: String?, field: String): String =
    id?.takeIf { cancellationAwareResult { isFullCommit(it) }.getOrDefault(false) }
        ?: throw GraphInputProblem("INVALID_INPUT", field, "请使用本仓库的完整提交 ID")
