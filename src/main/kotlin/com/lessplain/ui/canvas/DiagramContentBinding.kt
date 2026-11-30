package com.lessplain.ui.canvas

import com.lessplain.core.graph.SourceCluster
import com.lessplain.core.graph.SourceNode
import com.lessplain.diagram.UnderstandingDiagram
import com.lessplain.diagram.binding.bindNodeQuestionCounts
import com.lessplain.diagram.binding.bindPendingQuestionHandoff
import com.lessplain.diagram.interaction.setDraftNoteNodes
import com.lessplain.ide.UnderstandingService
import com.lessplain.ide.canvas.CanvasDraftHost
import com.lessplain.ide.canvas.GraphLayerKey
import com.lessplain.model.UnderstandingRecord
import com.lessplain.storage.GraphReferenceTarget
import com.lessplain.ui.materials.showMaterialReferences

internal fun UnderstandingDiagram.bindContentActions(
    service: UnderstandingService,
    recordId: String,
    source: (String) -> SourceNode?,
    clusterSource: (String) -> SourceCluster?,
    titleRecord: UnderstandingRecord? = null,
    onStaleSource: () -> Unit = {},
    draftHost: CanvasDraftHost = CanvasDraftHost(GraphLayerKey(recordId), editor = false),
): AutoCloseable {
    val actions = service.contentActions
    actions.attachCanvas(this, draftHost)
    val reference: (String, java.awt.Point) -> Unit = { id, point ->
        source(id)?.let { showMaterialReferences(service.project, this, point, GraphReferenceTarget(it.record.id, it.nodeId)) }
    }
    referenceCallbacks.add(reference)
    val subscriptions = listOf(
        AutoCloseable { referenceCallbacks.remove(reference) },
        bindQuestionOrigins(service, titleRecord, clusterSource, draftHost.editor),
        bindPendingQuestionHandoff(service),
        bindNodeQuestionCounts(service, source, onStaleSource),
        header.bindReference(titleRecord?.let { record ->
            { showMaterialReferences(service.project, this, header.popupAnchor, GraphReferenceTarget(record.id)) }
        }),
        header.bindEdit(titleRecord?.let { record ->
            { actions.editRecordTitle(record.id, this, header.popupAnchor) }
        }),
        onAddNodeNote { id -> source(id)?.let { actions.addNodeNote(it.record, it.nodeId, this, overlays.anchor) } },
        onRenameNode { id -> source(id)?.let { actions.renameNode(it.record, it.nodeId, this, overlays.anchor) } },
        onNoteBadgeClicked { id, component, point -> source(id)?.let {
            actions.showNodeNotes(it.record, it.nodeId, component, point)
        } },
        actions.onDraftNotesChanged(this) { sourceNodes ->
            val localNodes = nodeIds.filterTo(linkedSetOf()) { localId ->
                source(localId)?.let { (it.record.id to it.nodeId) in sourceNodes } == true
            }
            setDraftNoteNodes(localNodes)
        },
        if (titleRecord?.graph?.clusters.isNullOrEmpty()) onClusterTitleEdit { id -> clusterSource(id)?.let {
            actions.editRecordTitle(it.record.id, this, overlays.anchor)
        } } else AutoCloseable { },
    )
    return AutoCloseable { subscriptions.forEach(AutoCloseable::close) }
}
