package com.lessplain.diagram.viewport

import com.lessplain.diagram.UnderstandingDiagram
import com.lessplain.diagram.geometry.LayoutDirection
import com.lessplain.model.BrowseState
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** 图画布的相机定位和视口恢复。 */
internal fun UnderstandingDiagram.fitContent() {
    if (width <= 0 || height <= 0) return
    cameraTimer.stop()
    val bounds = layout.bounds
    zoom = min(width.toDouble() / max(bounds.width, 1.0),
        height.toDouble() / max(bounds.height, 1.0))
        .coerceIn(UnderstandingDiagram.MIN_ZOOM, UnderstandingDiagram.MAX_ZOOM)
    centerX = bounds.centerX
    centerY = bounds.centerY
    repaint()
    queueViewportSave()
}

internal fun UnderstandingDiagram.initializeViewport() {
    if (!layoutReady) {
        requestLayout()
        return
    }
    initializedViewport = true
    val saved = directionViewports[activeDirection] ?:
        if (activeDirection == LayoutDirection.VERTICAL) initialState else null
    if (saved != null && saved.hasPan && saved.panX.isFinite() && saved.panY.isFinite()) {
        zoom = saved.zoom
        centerX = saved.panX
        centerY = saved.panY
    } else {
        val focus = currentNodeId?.let(layout.nodes::get)?.bounds ?: layout.nodes.values.firstOrNull()?.bounds
            ?: layout.clusters.firstOrNull()?.bounds
        if (focus == null) fitContent()
        else if (layout.changeList) {
            // 首屏从第一项开始，保留工具栏空间，避免首项居中后上半屏留白。
            val top = max(controls.y + controls.height, 64) + 16
            zoom = min(1.0, (width - 112.0).coerceAtLeast(1.0) / focus.width).coerceAtLeast(UnderstandingDiagram.MIN_ZOOM)
            centerX = focus.centerX
            val first = layout.nodes.values.first().bounds
            val start = first.y + (height / 2.0 - top) / zoom
            val showBottom = focus.maxY + (52 - height / 2.0) / zoom
            centerY = max(start, min(focus.centerY, showBottom))
        } else {
            zoom = min(1.0, min(width / (focus.width + 180), height / (focus.height + 180)))
            centerX = focus.centerX
            centerY = focus.centerY
        }
    }
    repaint()
}

internal fun UnderstandingDiagram.restoreViewport(saved: BrowseState, persist: Boolean = true) {
    if (!saved.hasPan || !saved.panX.isFinite() || !saved.panY.isFinite()) return
    cameraTimer.stop()
    pendingCenterNodeId = null
    zoom = saved.zoom
    centerX = saved.panX
    centerY = saved.panY
    if (!persist) cancelViewportSave()
    repaint()
}

internal fun UnderstandingDiagram.centerOnNode(nodeId: String) {
    val bounds = layout.nodes[nodeId]?.bounds ?: return
    if (width <= 0 || height <= 0) {
        pendingCenterNodeId = nodeId
        return
    }
    pendingCenterNodeId = null
    if (layout.changeList) {
        val left = width / 2.0 + (bounds.x - centerX) * zoom
        val top = height / 2.0 + (bounds.y - centerY) * zoom
        if (left >= 0 && left + bounds.width * zoom <= width - 48 &&
            top >= controls.y + controls.height && top + bounds.height * zoom <= height - 44) return
    }
    moveCameraTo(bounds.centerX, bounds.centerY)
}

internal fun UnderstandingDiagram.focusCluster(id: String, animate: Boolean = true) {
    val cluster = layout.clusters.firstOrNull { it.id == id } ?: return
    if (width <= 0 || height <= 0) return
    if (animate) layers.unfold(id)
    val members = cluster.nodeIds.ifEmpty { clusterSpecs.firstOrNull { it.id == id }?.nodeIds.orEmpty() }
    val nodeId = overlays.clusterTargets[id]?.takeIf { it in members }
        ?: currentNodeId?.takeIf { it in members } ?: members.firstOrNull()
    val target = nodeId?.let { layout.nodes[it]?.bounds } ?: cluster.bounds
    val x = target.centerX
    val y = target.centerY
    if (animate) moveCameraTo(x, y) else {
        centerX = x
        centerY = y
        repaint()
        queueViewportSave()
    }
    selectedNodeId = nodeId
    currentNodeId = selectedNodeId
    if (nodeId != null) overlays.clusterTargets[id] = nodeId
    if (animate) selectedNodeId?.let { node -> clusterCallbacks.toList().forEach { it(node) } }
    repaint()
}

internal fun UnderstandingDiagram.requestFocusCluster(id: String) {
    pendingFocusClusterId = id
    applyPendingClusterFocus()
}

/** 保留请求聚焦的分组，跨越尺寸变化直到异步布局就绪。 */
internal fun UnderstandingDiagram.applyPendingClusterFocus() {
    if (!layoutReady || width <= 0 || height <= 0) return
    pendingFocusClusterId?.let { id ->
        pendingFocusClusterId = null
        focusCluster(id, animate = false)
    }
}

internal fun UnderstandingDiagram.moveCameraTo(x: Double, y: Double) {
    if (cameraTimer.isRunning && abs(cameraMotion.targetX - x) < 0.5 &&
        abs(cameraMotion.targetY - y) < 0.5) return
    cameraTimer.stop()
    cameraMotion.retarget(centerX, centerY, x, y, System.nanoTime())
    if (!isShowing || !hasPainted || java.lang.Boolean.getBoolean("lessplain.reduceMotion") ||
        (abs(centerX - x) < 0.5 && abs(centerY - y) < 0.5)) {
        centerX = x
        centerY = y
        repaint()
        queueViewportSave()
        return
    }
    cameraTimer.start()
}

internal fun UnderstandingDiagram.advanceCamera() {
    val now = System.nanoTime()
    val position = cameraMotion.positionAt(now)
    centerX = position.x
    centerY = position.y
    if (cameraMotion.isFinished(now)) {
        cameraTimer.stop()
        queueViewportSave()
    }
    repaint()
}
