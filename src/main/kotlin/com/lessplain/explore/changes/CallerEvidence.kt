package com.lessplain.explore.changes

import com.lessplain.explore.materials.inspectMaterial
import com.lessplain.ide.UnderstandingService
import com.lessplain.model.*
import com.lessplain.storage.records.currentRecords
import com.lessplain.storage.search.candidatesAt
import com.lessplain.storage.sha256

/** 同行多次调用，必须命中具体的关注区间。无法唯一定位的材料不进入路径。 */
internal fun Caller.coveredBy(anchor: SourceAnchor, text: String): Boolean {
    if (anchor.path.replace('\\', '/') != path || anchor.version.removePrefix("sha256:") != version) return false
    val start = text.indexOf(anchor.text)
    if (start < 0 || text.indexOf(anchor.text, start + 1) >= 0) return false
    return offset - start in (anchor.focusStart ?: 0) until (anchor.focusEnd ?: anchor.text.length)
}

internal fun UnderstandingService.callerEvidence(caller: Caller, snapshot: String): List<GraphCitation> {
    require(sha256(snapshot) == caller.version) { "调用方与目标提交不一致" }
    val candidates = repository.candidatesAt(caller.path, caller.version, caller.line)
    val records = repository.currentRecords(candidates.map { it.recordId })
    return candidates.asSequence().filter { ref ->
        val record = records[ref.recordId] ?: return@filter false
        if (record.revision != ref.revision) return@filter false
        val node = record.graph.nodes.singleOrNull { it.id == ref.nodeId } ?: return@filter false
        if (record.graph.evidenceFor(node).none { caller.coveredBy(it, snapshot) }) return@filter false
        val material = inspectMaterial(project, record, node) ?: return@filter false
        material.reason == null
    }.take(4).toList()
}
