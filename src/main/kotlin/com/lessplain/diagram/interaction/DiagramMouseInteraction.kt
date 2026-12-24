package com.lessplain.diagram.interaction

import com.intellij.util.ui.JBUI
import com.lessplain.diagram.UnderstandingDiagram
import com.lessplain.diagram.controls.popup.showEdgeMenu
import com.lessplain.diagram.render.DiagramNodeAction
import com.lessplain.ide.canvas.GraphNodePosition
import java.awt.Cursor
import java.awt.Point
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.event.MouseWheelEvent
import kotlin.math.pow

/** 处理单张图的拖动、平移、悬停和滚轮交互。 */
internal class DiagramMouseInteraction(
    private val diagram: UnderstandingDiagram,
    private val nodeMenu: (String, Point) -> Unit = diagram::showNodeMenu,
    private val edgeMenu: (com.lessplain.model.GraphEdge, Point) -> Unit = diagram::showEdgeMenu,
) : MouseAdapter() {
    private var pressPoint: Point? = null
    private var previousDragPoint: Point? = null
    private var draggedNodeId: String? = null
    private var dragged = false
    private var panning = false

    override fun mousePressed(event: MouseEvent) {
        if (event.button != MouseEvent.BUTTON1 && event.button != MouseEvent.BUTTON3) return
        panning = event.button == MouseEvent.BUTTON3 || event.isPopupTrigger
        dragged = false
        pressPoint = event.point
        previousDragPoint = event.point
        draggedNodeId = null
        if (panning) {
            diagram.requestFocusInWindow()
            return
        }
        diagram.requestFocusInWindow()
        diagram.overlays.pressed(event.point)
        if (diagram.expansionActionAt(event.point) == null && diagram.copyActionAt(event.point) == null && diagram.questionActionAt(event.point) == null &&
            diagram.noteActionAt(event.point) == null && diagram.detailActionAt(event.point) == null) {
            if (diagram.layers.perspective == null && diagram.details.node == null && diagram.layers.compactIds.isEmpty())
                draggedNodeId = diagram.draggableNodeAt(event.point)
        }
        dragged = false
    }

    override fun mouseDragged(event: MouseEvent) {
        val previous = previousDragPoint ?: return
        if ((pressPoint?.distance(event.point) ?: 0.0) > 3.0) dragged = true
        if (!panning && draggedNodeId == null) return
        if (!dragged) return
        diagram.layers.hoveredLink = null
        diagram.cameraTimer.stop()
        if (panning) diagram.cursor = Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR)
        val nodeId = draggedNodeId
        if (nodeId != null) {
            val b = diagram.layout.nodes[nodeId]?.bounds ?: return
            val position = GraphNodePosition(b.x + (event.x - previous.x) / diagram.zoom,
                b.y + (event.y - previous.y) / diagram.zoom)
            diagram.manual.update(diagram.nodePositions + (nodeId to position), dragging = true)
        } else {
            diagram.centerX -= (event.x - previous.x) / diagram.zoom
            diagram.centerY -= (event.y - previous.y) / diagram.zoom
        }
        previousDragPoint = event.point
        diagram.repaint()
    }

    override fun mouseReleased(event: MouseEvent) {
        if (panning && !dragged) {
            val node = diagram.nodeAt(event.point)
            if (node != null) nodeMenu(node, event.point)
            else diagram.edgeAt(event.point)?.let { edgeMenu(it, event.point) }
        }
        if (event.button == MouseEvent.BUTTON1 && diagram.retryFailedLayout()) return
        if (event.button == MouseEvent.BUTTON1 && !panning && !dragged) {
            val expansion = diagram.expansionActionAt(event.point)
            val copyNode = diagram.copyActionAt(event.point)
            val questionNode = diagram.questionActionAt(event.point)
            val noteNode = diagram.noteActionAt(event.point)
            val detailNode = diagram.detailActionAt(event.point)
            val fold = diagram.clusterFoldAt(event.point)
            val origin = diagram.clusterQuestionAt(event.point)
            val titleEdit = diagram.clusterEditAt(event.point)
            if (fold != null) diagram.layers.fold(fold)
            else if (origin != null) diagram.originCallbacks.toList().forEach { it(origin) }
            else if (titleEdit != null) diagram.titleCallbacks.toList().forEach { it(titleEdit) }
            else if (expansion != null) diagram.expansions.node(expansion)?.perform?.invoke()
            else if (noteNode != null) {
                if (diagram.hasNodeNote(noteNode)) {
                    diagram.noteCallbacks.toList().forEach { it(noteNode, diagram, event.point) }
                } else diagram.addNoteCallbacks.toList().forEach { it(noteNode) }
            }
            else if (detailNode != null) diagram.details.open(detailNode)
            else if (diagram.details.click(event.point)) event.consume()
            else if (copyNode != null) diagram.copyCallbacks.toList().forEach { it(copyNode) }
            else if (questionNode != null) diagram.questionCallbacks.toList().forEach { it(questionNode) }
            else {
                val node = diagram.nodeAt(event.point)
                if (diagram.details.node != null) diagram.details.dismiss()
                val edge = diagram.candidateEdgeAt(event.point)
                if (edge != null) diagram.routeNavigation?.selectCandidateEdge(edge)
                else if (node != null) diagram.selectUnderstandingNode(node, notify = true)
                else if (diagram.routeChoice.edgeIds.isEmpty() && diagram.edgeLabelCallbacks.isEmpty()) {
                    diagram.edgeAt(event.point)?.takeIf { diagram.expansions.edge(it.id) != null }
                        ?.let { edgeMenu(it, event.point) }
                }
            }
        }
        previousDragPoint = null
        if (!panning) diagram.overlays.released(event.point, dragged)
        pressPoint = null
        if (dragged) {
            if (draggedNodeId != null) diagram.commitNodePositions()
            else if (panning) diagram.queueViewportSave()
        }
        draggedNodeId = null
        panning = false
        diagram.cursor = Cursor.getDefaultCursor()
    }

    override fun mouseClicked(event: MouseEvent) {
        if (event.button == MouseEvent.BUTTON1 && event.clickCount == 2) {
            if (diagram.clusterFoldAt(event.point) != null || diagram.clusterQuestionAt(event.point) != null ||
                diagram.clusterEditAt(event.point) != null) return
            val edge = diagram.edgeAt(event.point)
            if (edge != null && diagram.edgeLabelCallbacks.isNotEmpty()) {
                diagram.edgeLabelCallbacks.toList().forEach { it(edge.id) }; event.consume(); return
            }
            diagram.clusterTitleAt(event.point)?.let { id ->
                diagram.titleCallbacks.toList().forEach { it(id) }
                event.consume()
            }
        }
    }

    override fun mouseMoved(event: MouseEvent) {
        val detail = diagram.details.hover(event.point)
        val hover = diagram.hoverNodeAt(event.point)
        val oldHover = diagram.hoveredNodeId
        val oldAction = diagram.hoveredAction
        val edge = diagram.candidateEdgeAt(event.point)
        if (edge != null) diagram.routeNavigation?.previewEdge(edge)
        else if (hover in diagram.choiceTargets) diagram.routeNavigation?.previewCandidateNode(hover)
        diagram.layers.hoveredLink = if (hover == null && diagram.layout.connections.isNotEmpty() &&
            diagram.routeChoice.edgeIds.isEmpty()) diagram.edgeAt(event.point)?.id?.takeIf { it in diagram.layout.connections }
            else null
        diagram.hoveredNodeId = hover
        diagram.hoveredAction = when {
            diagram.expansionActionAt(event.point) != null -> DiagramNodeAction.EXPAND
            diagram.copyActionAt(event.point) != null -> DiagramNodeAction.COPY
            diagram.questionActionAt(event.point) != null -> DiagramNodeAction.QUESTIONS
            diagram.noteActionAt(event.point) != null -> DiagramNodeAction.NOTE
            diagram.detailActionAt(event.point) != null -> DiagramNodeAction.DETAILS
            else -> null
        }
        diagram.overlays.moved(event.point)
        if (oldHover != hover || oldAction != diagram.hoveredAction) diagram.repaint()
        diagram.cursor = if (detail || edge != null || hover != null || diagram.hoveredAction != null ||
            diagram.clusterFoldAt(event.point) != null || diagram.clusterTitleAt(event.point) != null) Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        else Cursor.getDefaultCursor()
    }

    override fun mouseExited(event: MouseEvent) {
        diagram.details.hover(null)
        diagram.layers.hoveredLink = null
        diagram.hoveredNodeId = null
        diagram.hoveredAction = null
        diagram.overlays.exited()
        diagram.repaint()
    }

    override fun mouseWheelMoved(event: MouseWheelEvent) {
        if (event.isConsumed || event.preciseWheelRotation == 0.0) return
        diagram.cameraTimer.stop()
        diagram.layers.hoveredLink = null
        if (!event.isControlDown && !event.isShiftDown &&
            diagram.details.scroll(event.point, event.preciseWheelRotation.compareTo(0.0))) {
            event.consume()
            return
        }
        if (event.isControlDown) {
            val before = diagram.screenToWorld(event.point)
            diagram.zoom *= 1.12.pow(-event.preciseWheelRotation)
            val after = diagram.screenToWorld(event.point)
            diagram.centerX += before.x - after.x
            diagram.centerY += before.y - after.y
        } else {
            val unit = if (event.scrollType == MouseWheelEvent.WHEEL_BLOCK_SCROLL) {
                (if (event.isShiftDown) diagram.width else diagram.height) * 0.9
            } else event.scrollAmount * JBUI.scale(16).toDouble()
            val distance = event.preciseWheelRotation * unit / diagram.zoom
            if (event.isShiftDown) diagram.centerX += distance else diagram.centerY += distance
        }
        event.consume()
        diagram.repaint()
        diagram.queueViewportSave()
    }
}
