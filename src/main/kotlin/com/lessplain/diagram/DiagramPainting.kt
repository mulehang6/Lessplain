package com.lessplain.diagram

import com.lessplain.diagram.interaction.*
import com.lessplain.diagram.geometry.DiagramTextMetrics
import com.lessplain.diagram.render.DiagramCanvasPainter
import com.lessplain.diagram.render.DiagramPaintState
import com.lessplain.ui.components.UnderstandingUiStyle
import java.awt.Graphics

/** 从 Swing 画布采样一帧，再交给无画布依赖的绘制器。 */
internal fun UnderstandingDiagram.paintDiagram(graphics: Graphics, choicePhase: Float) {
    DiagramCanvasPainter.paint(graphics, DiagramPaintState(transition.frame ?: layout, width, height,
        zoom * transition.zoomFactor, centerX, centerY, currentNodeId, hoveredNodeId, hoveredAction, questionCounts,
        pendingNoteCounts,
        startIds, endIds, highlightedEdgeIds, choiceTargets, choicePhase, copiedNodeId,
        animateFlow, flowPhase, overlays.titles, branchIds, draftNoteNodes,
        routeChoice.edgeIds, routeChoice.focusedEdgeId ?: layers.activeLink ?: expansions.selectedEdge, routeChoice.focusedNodeId, actionAvailability(), questionClusterIds = questionClusterIds, detailNodes = details.nodes,
        expansionNodes = expansions.enabled, existingChildren = expansions.available,
        expanded = details.content(), moving = transition.frame != null || layout === manual.preview))
    if (!layoutReady || layoutFailure != null) {
        val message = layoutFailure?.let { "布局失败：$it（点击重试）" } ?: "正在排版…"
        graphics.font = DiagramTextMetrics.font()
        graphics.color = if (layoutFailure != null) UnderstandingUiStyle.failure else UnderstandingUiStyle.muted
        graphics.drawString(message, 18, height - 22)
    }
}

internal fun UnderstandingDiagram.diagramTooltip(event: java.awt.event.MouseEvent): String? {
    details.tooltip(event.point)?.let { return it }
    noteActionAt(event.point)?.let { return if (hasNodeNote(it)) null else "添加注释" }
    clusterFoldAt(event.point)?.let { return "收起分组" }
    clusterQuestionAt(event.point)?.let { return "查看这个回答的原始提问" }
    clusterEditAt(event.point)?.let { return "编辑标题" }
    expansionActionAt(event.point)?.let { return expansions.node(it)?.label }
    copyActionAt(event.point)?.let { return "复制" }
    questionActionAt(event.point)?.let { return "查看 ${questionCounts.getValue(it)} 个追问" }
    val id = hoveredNodeId ?: return null
    val placed = (transition.frame ?: layout).nodes[id] ?: return null
    return placed.node.label.takeIf { placed.bounds.contains(screenToWorld(event.point)) }
}
