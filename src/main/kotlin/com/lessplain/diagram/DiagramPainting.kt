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
        routeChoice.edgeIds, routeChoice.focusedEdgeId ?: layers.activeLink, routeChoice.focusedNodeId, actionAvailability(), questionClusterIds = questionClusterIds, referencedNodes = referencedNodes(), lessons = lessons,
        moving = transition.frame != null))
    if (!layoutReady || layoutFailure != null) {
        val message = layoutFailure?.let { "布局失败：$it（点击重试）" } ?: "正在排版…"
        graphics.font = DiagramTextMetrics.font()
        graphics.color = if (layoutFailure != null) UnderstandingUiStyle.failure else UnderstandingUiStyle.muted
        graphics.drawString(message, 18, height - 22)
    }
}

internal fun UnderstandingDiagram.diagramTooltip(event: java.awt.event.MouseEvent): String? {
    lessons.hit(event.point)?.let { return it.row?.title ?: if (lessons.size?.node == it.node) "收起教程" else "展开教程" }
    noteActionAt(event.point)?.let { return if (hasNodeNote(it)) null else "添加注释" }
    clusterQuestionAt(event.point)?.let { return "查看这个回答的原始提问" }
    clusterEditAt(event.point)?.let { return "编辑标题" }
    copyActionAt(event.point)?.let { return "复制" }
    questionActionAt(event.point)?.let { return "查看 ${questionCounts.getValue(it)} 个追问" }
    nodeAt(event.point)?.let { id ->
        return if (id == hoveredNodeId) layout.nodes[id]?.node?.label else null
    }
    return edgeTooltipAt(event.point)
}
