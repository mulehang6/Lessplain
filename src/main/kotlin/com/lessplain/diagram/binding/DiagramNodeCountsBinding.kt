package com.lessplain.diagram.binding

import com.lessplain.core.background.LatestBackgroundRead
import com.lessplain.core.graph.SourceNode
import com.lessplain.diagram.UnderstandingDiagram
import com.lessplain.ide.UnderstandingService
import com.lessplain.storage.questions.NodeQuestionCounts
import com.lessplain.storage.questions.NodeQuestionKey
import com.lessplain.storage.questions.nodeQuestionCounts

/** 根图和追问画布共用后台计数；来源映射固定，不随项目当前节点变化。 */
internal fun UnderstandingDiagram.bindNodeQuestionCounts(
    service: UnderstandingService,
    source: (String) -> SourceNode?,
    onStaleSource: () -> Unit,
): AutoCloseable {
    val sources = nodeIds.mapNotNull { localId -> source(localId)?.let { localId to it } }.toMap()
    val records = sources.values.map { it.record }.distinctBy { it.id }
    lateinit var refresh: () -> Unit
    val loader = LatestBackgroundRead<NodeQuestionCounts>(service::readBackground) { result ->
        if (!disposed) result.onSuccess { counts ->
            controls.showCountsFailure(null)
            if (records.any { counts.revisions[it.id] != it.revision }) onStaleSource()
            fun local(values: Map<NodeQuestionKey, Int>): Map<String, Int> = sources.mapNotNull { (localId, origin) ->
                values[NodeQuestionKey(origin.record.id, origin.nodeId)]?.let { localId to it }
            }.toMap()
            setQuestionCounts(local(counts.answered))
            setPendingNoteCounts(local(counts.pending))
        }.onFailure { controls.showCountsFailure(it, refresh) }
    }
    refresh = { loader.request {
        service.repository.nodeQuestionCounts(records.map { it.id }).also { counts ->
            records.filter { counts.revisions[it.id] != it.revision }.forEach { record ->
                com.lessplain.core.background.cancellationAwareResult { service.storage.loadRecord(record.id) }
            }
        }
    }
    }
    val subscription = service.onChanged(refresh)
    refresh()
    return AutoCloseable { subscription.close(); loader.close(); controls.showCountsFailure(null) }
}
