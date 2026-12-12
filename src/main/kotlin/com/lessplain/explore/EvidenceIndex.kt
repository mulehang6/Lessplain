package com.lessplain.explore

import com.intellij.openapi.project.Project
import com.lessplain.ide.UnderstandingService
import com.lessplain.ide.source.*
import com.lessplain.model.*
import com.lessplain.storage.getRecordVersion
import com.lessplain.storage.sha256
import com.lessplain.storage.sourceRecords

/** 位置、文件指纹、材料来源分别呈现；未解析到的同名实体不自动合并。 */
internal data class Material(
    val record: UnderstandingRecord,
    val node: GraphNode,
    val anchor: SourceAnchor,
    val location: String,
    val reason: String?,
    val origin: Boolean = false,
    val historical: Boolean = false,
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
            commitSourceDocuments(project) {
                dependencies.any { a ->
                    val resolved = resolveSourceInReadAction(project, a)
                    sourceEvidenceMessage(resolved.located) != null ||
                        resolved.document?.text?.let(::sha256) != a.version.removePrefix("sha256:")
                }
            }
        }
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

internal fun UnderstandingService.related(record: UnderstandingRecord, node: GraphNode?, projectWide: Boolean): List<Material> {
    val source = node?.let(record.graph::sourceAnchor)
    val ref = node?.citation
    val pinned = ref?.let { repository.getRecordVersion(it.recordId, it.revision) }
    val active = repository.sourceRecords()
    val candidates = (listOfNotNull(pinned, record) + active)
        .distinctBy { it.id to it.revision }
    val revisions = active.associate { it.id to it.revision }
    return candidates.flatMap { r ->
        r.graph.nodes.mapNotNull { n ->
            val anchor = r.graph.sourceAnchor(n) ?: return@mapNotNull null
            val original = r == pinned && ref.nodeId == n.id
            if (!projectWide && !original && anchor.path != source?.path && n.citation?.recordId != record.id) null
            else Triple(r, n, original)
        }
    }.sortedBy { (r, n, original) ->
        when {
            original -> 0
            n.citation?.recordId == record.id && n.citation.nodeId == node?.id -> 1
            r == record && n == node -> 2
            source?.let { r.graph.sourceAnchor(n)?.sameExcerpt(it) } == true -> 3
            else -> 4
        }
    }.mapNotNull { (r, n, original) ->
        val m = inspectMaterial(project, r, n, original) ?: return@mapNotNull null
        m.copy(historical = revisions[r.id] != r.revision)
    }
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
        "task" to "用 lessplain_graph_read(view=evidence, id=citation.recordId, query=citation.nodeId) 只读取此节点。核验后用 lessplain_graph_create 建立独立理解图，在复用节点保留 sourceId 和 citation。只分析新问题缺少的部分。",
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
