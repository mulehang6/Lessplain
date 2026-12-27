package com.lessplain.explore.changes

import com.intellij.openapi.project.Project
import com.lessplain.core.background.cancellationAwareResult
import com.lessplain.ide.source.anchor.AnchorSourceSnapshot
import com.lessplain.ide.source.anchor.validateResolvedAnchors
import com.lessplain.model.GraphBasis
import com.lessplain.model.SourceAnchor
import com.lessplain.model.UnderstandingGraph
import java.nio.file.Path

internal data class ComparisonFocus(val file: Snapshot, val location: DiffLocation)

/** 一次后台请求按路径复用 Git 快照。版本不符时绝不改用工作区同名文件。 */
internal class ComparisonSources(root: Path, basis: GraphBasis) {
    constructor(project: Project, basis: GraphBasis) : this(Path.of(requireNotNull(project.basePath)), basis)

    private val git = RevisionDiff(root)
    private val versions = Versions(requireNotNull(basis.base), requireNotNull(basis.head))
    private val files = mutableMapOf<String, Snapshot>()

    private fun file(anchor: SourceAnchor): Snapshot {
        val path = anchor.path.replace('\\', '/')
        return files.getOrPut(path) {
            val before = git.contents(versions.base, path)
            val after = git.contents(versions.head, path)
            require(before != null || after != null) { "比较两端均无此文件：$path" }
            Snapshot(path, before.orEmpty(), after.orEmpty(), versions)
        }
    }

    fun prepare(graph: UnderstandingGraph): UnderstandingGraph {
        val snapshots = mutableMapOf<Pair<String, Boolean>, AnchorSourceSnapshot>()
        return validateResolvedAnchors(graph) { anchor ->
            val snapshot = file(anchor)
            val old = requireNotNull(snapshot.oldSide(anchor)) { "文件版本与比较两端均不一致，请按提交重新取证" }
            snapshots.getOrPut(snapshot.path to old) {
                AnchorSourceSnapshot(if (old) snapshot.before else snapshot.after) { null }
            }
        }
    }

    fun focus(anchor: SourceAnchor): ComparisonFocus = file(anchor).focus(anchor)

    fun issue(anchor: SourceAnchor): String? =
        cancellationAwareResult { focus(anchor) }.exceptionOrNull()?.let { it.message ?: "无法读取比较版本" }
}

internal fun Snapshot.focus(anchor: SourceAnchor) = ComparisonFocus(this, requireNotNull(locate(anchor)) {
    "比较版本中找不到唯一的源码证据：$path"
})
