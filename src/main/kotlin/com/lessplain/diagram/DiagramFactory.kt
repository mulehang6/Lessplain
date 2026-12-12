package com.lessplain.diagram

import com.lessplain.model.DiagramCluster
import com.lessplain.model.UnderstandingRecord

internal fun createUnderstandingDiagram(
    record: UnderstandingRecord,
    initialState: com.lessplain.model.BrowseState? = null,
    clusters: List<DiagramCluster> = if (record.parentId == null) record.graph.clusters
        .map { DiagramCluster(it.id, (it.parents.orEmpty() + it.title).joinToString("  ›  "), it.nodeIds.toSet()) } else emptyList(),
): UnderstandingDiagram = UnderstandingDiagram(record, initialState, clusters)
