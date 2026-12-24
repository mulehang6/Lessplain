package com.lessplain.diagram

import com.lessplain.diagram.layout.cache.PreparedClusterLayout
import com.lessplain.diagram.layout.cache.initialLayout
import com.lessplain.diagram.layout.cache.rootClusters
import com.lessplain.model.UnderstandingRecord
import com.lessplain.model.graph.DiagramCluster

internal fun createUnderstandingDiagram(
    record: UnderstandingRecord,
    initialState: com.lessplain.model.BrowseState? = null,
    clusters: List<DiagramCluster>? = null,
    prepared: PreparedClusterLayout? = null,
): UnderstandingDiagram {
    if (clusters != null) return UnderstandingDiagram(record, initialState, clusters)
    val groups = record.rootClusters()
    if (prepared == null) return UnderstandingDiagram(record, initialState, groups)
    return UnderstandingDiagram(record, initialState, groups) { direction ->
        prepared.lookup(record, direction, create = true) ?: record.initialLayout(direction)
    }
}
