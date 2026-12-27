package com.lessplain.explore.materials

import com.intellij.openapi.project.Project
import com.lessplain.ide.UnderstandingService
import com.lessplain.explore.changes.ComparisonSources
import java.nio.file.Path
import com.lessplain.ide.source.*
import com.lessplain.ide.source.anchor.commitSourceDocuments
import com.lessplain.model.*
import com.lessplain.model.graph.sourceAnchor
import com.lessplain.storage.records.currentRecords
import com.lessplain.storage.records.getRecordVersion
import com.lessplain.storage.search.MATCH_PAGE
import com.lessplain.storage.search.sourceMatches
import com.lessplain.storage.sha256

/** 位置、文件指纹、材料来源分别呈现；未解析到的同名实体不自动合并。 */
internal data class Material(
    val record: UnderstandingRecord,
    val node: GraphNode,
    val anchor: SourceAnchor,
    val location: String,
    val reason: String?,
    val origin: Boolean = false,
    val historical: Boolean = false,
    val match: String = "",
) {
    val citation get() = GraphCitation(record.id, record.revision, node.id)
    val title get() = record.displayTitle ?: record.question
    val state get() = if (reason == null) "版本一致" else "待核验 · $reason"
}

internal fun inspectMaterial(project: Project, record: UnderstandingRecord, node: GraphNode, origin: Boolean = false): Material? {
    val graph = record.graph
    val anchor = graph.sourceAnchor(node) ?: return null
    val sourceIssue = if (node.citation == null) null else {
        val repo = project.getService(UnderstandingService::class.java).repository
        checkCitation(node.citation, { ref -> repo.getRecordVersion(ref.recordId, ref.revision) }) { r, n ->
            val dependencies = r.graph.evidenceFor(n)
            if (r.basis?.kind == "comparison") {
                val sources = ComparisonSources(Path.of(requireNotNull(project.basePath)), r.basis)
                dependencies.any { sources.issue(it) != null }
            } else commitSourceDocuments(project) {
                dependencies.any { a ->
                    val resolved = resolveSourceInReadAction(project, a)
                    sourceEvidenceMessage(resolved.located) != null ||
                        resolved.document?.text?.let(::sha256) != a.version.removePrefix("sha256:")
                }
            }
        }
    }
    if (record.basis?.kind == "comparison") {
        val sources = ComparisonSources(Path.of(requireNotNull(project.basePath)), record.basis)
        val reason = graph.evidenceFor(node).firstNotNullOfOrNull(sources::issue)
        return Material(record, node, anchor, "提交对比", reason ?: sourceIssue, origin)
    }
    return commitSourceDocuments(project) {
        val sources = graph.evidenceFor(node).associateWith { resolveSourceInReadAction(project, it) }
        val primary = sources.getValue(anchor)
        val location = when (primary.located.location) {
            LocationStatus.EXACT -> "原位"
            LocationStatus.RELOCATED -> "已重定位"
            LocationStatus.AMBIGUOUS -> "多个候选"
            LocationStatus.UNRESOLVED -> "未定位"
        }
        val reason = sources.entries.firstNotNullOfOrNull { (a, resolution) ->
            val mismatch = sourceEvidenceMessage(resolution.located) ?: if (
                resolution.document?.text?.let(::sha256) != a.version.removePrefix("sha256:")
            ) "文件版本变化" else null
            mismatch?.let { if (a == anchor) it else "依赖 ${a.path} · $it" }
        }
        Material(record, node, anchor, location, reason ?: sourceIssue, origin)
    }
}

internal data class EvidencePage(val items: List<Material>, val hasNext: Boolean)

internal fun UnderstandingService.related(record: UnderstandingRecord, node: GraphNode?, projectWide: Boolean) =
    evidencePage(record, node, projectWide, "", 0).items

/** 先用本地键取一页候选，最多检查八个节点和一条固定出处。核验结果与匹配缘由分开。 */
internal fun UnderstandingService.evidencePage(
    record: UnderstandingRecord, node: GraphNode?, broad: Boolean, query: String, offset: Int,
): EvidencePage {
    val source = node?.let(record.graph::sourceAnchor)
    val matches = repository.sourceMatches(record.id, node?.id, source, broad, query, offset)
    val selected = matches.take(MATCH_PAGE)
    val reference = node?.citation?.takeIf { offset == 0 && !broad }
    val latest = repository.currentRecords(selected.map { it.id } + listOfNotNull(reference?.recordId))
    val origin = reference?.let { ref ->
        val current = latest[ref.recordId] ?: return@let null
        val prior = if (current.revision == ref.revision) current
            else repository.getRecordVersion(ref.recordId, ref.revision) ?: return@let null
        val saved = prior.graph.nodes.singleOrNull { it.id == ref.nodeId } ?: return@let null
        inspectMaterial(project, prior, saved, true)?.copy(
            historical = current.revision != ref.revision, match = "原始引用")
    }
    val page = selected.mapNotNull { hit ->
        val r = latest[hit.id] ?: return@mapNotNull null
        if (r.revision != hit.revision) return@mapNotNull null
        val n = r.graph.nodes.singleOrNull { it.id == hit.node } ?: return@mapNotNull null
        inspectMaterial(project, r, n)?.copy(match = hit.reason)
    }
    return EvidencePage((listOfNotNull(origin) + page).distinctBy { it.citation }, matches.size > MATCH_PAGE)
}

internal fun UnderstandingService.reuse(material: Material, question: String): Map<String, Any> {
    require(question.isNotBlank()) { "请输入新问题" }
    val (r, n, anchor) = material
    require(repository.getRecord(r.id).revision == r.revision) { "请从最新版材料重新选择证据" }
    val fresh = requireNotNull(inspectMaterial(project, r, n))
    require(fresh.reason == null) { "证据已变化，请先核验" }
    val context = core.captureContext(r.id, n.id, anchor)
    require(context.recordRevision == r.revision) { "材料已更新，请重试" }
    return mapOf(
        "question" to question.trim(), "contextId" to context.token,
        "citation" to material.citation, "path" to anchor.path, "version" to anchor.version,
        "focus" to anchor.focusedText.take(480),
        "task" to "用 lessplain_graph_read(view=evidence, id=citation.recordId, query=citation.nodeId) 只读取此节点。先判断该片段能回答新问题的哪一部分，若无关则舍弃。用 lessplain_graph_create 建立独立理解图，仅对实际复用的节点保留 sourceId 和 citation。补查新问题缺少的部分。",
    )
}

/** 沿固定版本检查上游依赖。删除、循环以及失效依赖都不能返回可复用的证据。 */
internal fun checkCitation(
    first: GraphCitation,
    lookup: (GraphCitation) -> UnderstandingRecord?,
    invalid: (UnderstandingRecord, GraphNode) -> Boolean,
): String? {
    val seen = mutableSetOf<GraphCitation>()
    var next: GraphCitation? = first
    while (next != null) {
        val ref = next
        if (!seen.add(ref)) return "循环引用"
        val source = lookup(ref) ?: return "原图已删除"
        val node = source.graph.nodes.singleOrNull { it.id == ref.nodeId } ?: return "原节点不可用"
        if (invalid(source, node)) return "原材料的源码或依赖已变化"
        next = node.citation
    }
    return null
}
