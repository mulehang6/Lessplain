package com.lessplain.diagram

import com.lessplain.diagram.layout.PreparedClusterLayout
import com.lessplain.diagram.layout.layoutUnderstandingClusters
import com.lessplain.diagram.layout.rootClusters
import com.lessplain.model.DiagramCluster
import com.lessplain.model.UnderstandingRecord

internal fun createUnderstandingDiagram(
    record: UnderstandingRecord,
    initialState: com.lessplain.model.BrowseState? = null,
    clusters: List<DiagramCluster>? = null,
    prepared: PreparedClusterLayout? = null,
): UnderstandingDiagram {
    if (clusters != null) return UnderstandingDiagram(record, initialState, clusters)
    val groups = record.rootClusters()
    if (prepared == null || groups.isEmpty()) return UnderstandingDiagram(record, initialState, groups)
    return UnderstandingDiagram(record, initialState, groups) { direction ->
        prepared.lookup(record, direction) ?: layoutUnderstandingClusters(record.graph, groups, direction)
    }
}
