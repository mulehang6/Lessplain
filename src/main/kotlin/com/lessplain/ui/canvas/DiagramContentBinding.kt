package com.lessplain.ui.canvas

import com.lessplain.core.graph.SourceCluster
import com.lessplain.core.graph.SourceNode
import com.lessplain.core.graph.CanvasSourceEdge
import com.lessplain.diagram.UnderstandingDiagram
import com.lessplain.diagram.binding.bindNodeQuestionCounts
import com.lessplain.diagram.binding.bindPendingQuestionHandoff
import com.lessplain.diagram.interaction.setDraftNoteNodes
import com.lessplain.ide.UnderstandingService
import com.lessplain.ide.canvas.CanvasDraftHost
import com.lessplain.ide.canvas.GraphLayerKey
import com.lessplain.ide.inlay.DetailControls
import com.lessplain.model.UnderstandingRecord
import com.lessplain.model.summary

internal fun UnderstandingDiagram.bindContentActions(
    service: UnderstandingService,
    recordId: String,
    source: (String) -> SourceNode?,
    edgeSource: (String) -> CanvasSourceEdge?,
    clusterSource: (String) -> SourceCluster?,
    titleRecord: UnderstandingRecord? = null,
    onStaleSource: () -> Unit = {},
    draftHost: CanvasDraftHost = CanvasDraftHost(GraphLayerKey(recordId), editor = false),
): AutoCloseable {
    titleRecord?.let {
        val title = it.displayTitle ?: it.question
        val info = it.basis.summary(it.createdAt)
        header.label.toolTipText = com.intellij.openapi.util.text.HtmlChunk.text("$title · $info").toString()
    }
    val actions = service.contentActions
    actions.attachCanvas(this, draftHost)
    edgeNoteAction = { id, point ->
        edgeSource(id)?.let { actions.showEdgeNotes(it.record, it.edgeId, this, point) }
    }
    val subscriptions = listOf(
        details.bind(source, service::dismissDetail) { origin, row ->
            service.selectDetail(origin, row, !navigationPinned, DetailControls(
                topic = details.fileIndex,
                topics = details.topicCount,
                move = { details.moveStep(row, it) },
                switch = { details.moveTopic(row, it) },
                exit = { details.closeReading(row) },
            ))
        },
        bindQuestionOrigins(service, titleRecord, clusterSource, draftHost.editor),
        bindPendingQuestionHandoff(service),
        bindNodeQuestionCounts(service, source, onStaleSource),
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
    return AutoCloseable {
        edgeNoteAction = null
        subscriptions.forEach(AutoCloseable::close)
    }
}
