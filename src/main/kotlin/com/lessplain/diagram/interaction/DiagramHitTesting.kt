package com.lessplain.diagram.interaction

import com.lessplain.diagram.UnderstandingDiagram
import com.lessplain.diagram.geometry.DiagramClusterText
import com.lessplain.diagram.render.DiagramActionAvailability
import com.lessplain.diagram.render.DiagramNodePainter
import java.awt.Point
import java.awt.geom.Point2D

/** 指针输入和提示共用图坐标下的命中区域。 */
internal fun UnderstandingDiagram.screenToWorld(point: Point): Point2D.Double = Point2D.Double(
    centerX + (point.x - width / 2.0) / (zoom * transition.zoomFactor),
    centerY + (point.y - height / 2.0) / (zoom * transition.zoomFactor),
)

internal fun UnderstandingDiagram.clusterFoldAt(point: Point): String? {
    val world = screenToWorld(point)
    return (transition.frame ?: layout).clusters.firstOrNull { DiagramClusterText.foldBounds(it).contains(world) }?.id
}

internal fun UnderstandingDiagram.clusterTitleAt(point: Point): String? {
    val world = screenToWorld(point)
    return (transition.frame ?: layout).clusters.firstOrNull { DiagramClusterText.titleBounds(it).createUnion(DiagramClusterText.editBounds(it)).contains(world) }?.id
}

internal fun UnderstandingDiagram.nodeAt(point: Point): String? {
    val world = screenToWorld(point)
    return (transition.frame ?: layout).nodes.values.firstOrNull { it.bounds.contains(world) }?.node?.id
}

internal fun UnderstandingDiagram.draggableNodeAt(point: Point): String? {
    nodeAt(point)?.let { return it }
    val world = screenToWorld(point)
    val padding = 9.0 / zoom
    return (transition.frame ?: layout).nodes.values.asSequence().filter { placed ->
        val b = placed.bounds
        if (b.isEmpty) return@filter false
        world.x >= b.minX - padding && world.x <= b.maxX + padding &&
            world.y >= b.minY - padding && world.y <= b.maxY + padding
    }.minByOrNull { placed ->
        val b = placed.bounds
        val dx = (world.x - b.centerX) / b.width
        val dy = (world.y - b.centerY) / b.height
        dx * dx + dy * dy
    }?.node?.id
}

internal fun UnderstandingDiagram.hoverNodeAt(point: Point): String? {
    val world = screenToWorld(point)
    val padding = 9.0 / zoom
    val actionEnd = 40.0
    val actionTop = 20.0
    expansionActionAt(point)?.let { return it }
    detailActionAt(point)?.let { return it }
    hoveredNodeId?.let { id ->
        (transition.frame ?: layout).nodes[id]?.bounds?.takeUnless { it.isEmpty }?.let { bounds ->
            if (world.x >= bounds.x - padding && world.x <= bounds.maxX + padding &&
                world.y >= bounds.y - actionTop - padding && world.y <= bounds.maxY + actionEnd + padding) return id
        }
    }
    return (transition.frame ?: layout).nodes.values.firstOrNull { placed ->
        val bounds = placed.bounds
        if (bounds.isEmpty) return@firstOrNull false
        world.x >= bounds.x - padding && world.x <= bounds.maxX + padding &&
            world.y >= bounds.y - padding && world.y <= bounds.maxY + padding
    }?.node?.id
}

/** 已生成的入口无需先悬停。空入口只在实际显示时接受点击。 */
internal fun UnderstandingDiagram.expansionActionAt(point: Point): String? {
    val world = screenToWorld(point)
    fun matches(id: String): Boolean {
        val box = (transition.frame ?: layout).nodes[id]?.bounds ?: return false
        return !box.isEmpty && DiagramNodePainter.expansionBounds(box).contains(world)
    }
    return hoveredNodeId?.takeIf { it in expansions.enabled && matches(it) }
        ?: expansions.available.firstOrNull(::matches)
}

internal fun UnderstandingDiagram.copyActionAt(point: Point): String? {
    if (copyCallbacks.isEmpty()) return null
    val world = screenToWorld(point)
    val id = hoveredNodeId ?: return null
    return id.takeIf { (transition.frame ?: layout).nodes[it]?.bounds?.let { bounds ->
        !bounds.isEmpty && DiagramNodePainter.copyBounds(bounds).contains(world)
    } == true }
}

internal fun UnderstandingDiagram.questionActionAt(point: Point): String? {
    if (questionCallbacks.isEmpty()) return null
    val world = screenToWorld(point)
    val id = hoveredNodeId?.takeIf { (questionCounts[it] ?: 0) > 0 } ?: return null
    return id.takeIf { (transition.frame ?: layout).nodes[it]?.bounds?.let { bounds ->
        !bounds.isEmpty && DiagramNodePainter.questionBounds(bounds).contains(world)
    } == true }
}

internal fun UnderstandingDiagram.noteActionAt(point: Point): String? {
    if (noteCallbacks.isEmpty() || (pendingNoteCounts.isEmpty() && draftNoteNodes.isEmpty())) {
        val id = hoveredNodeId ?: return null
        if (addNoteCallbacks.isEmpty() || hasNodeNote(id)) return null
        val box = (transition.frame ?: layout).nodes[id]?.bounds ?: return null
        return id.takeIf { !box.isEmpty && DiagramNodePainter.noteBounds(box).contains(screenToWorld(point)) }
    }
    val world = screenToWorld(point)
    return (transition.frame ?: layout).nodes.values.firstOrNull { placed ->
        (if (hasNodeNote(placed.node.id)) noteCallbacks.isNotEmpty() else placed.node.id == hoveredNodeId && addNoteCallbacks.isNotEmpty()) &&
            !placed.bounds.isEmpty && DiagramNodePainter.noteBounds(placed.bounds).contains(world)
    }?.node?.id
}

internal fun UnderstandingDiagram.detailActionAt(point: Point): String? {
    val placed = (transition.frame ?: layout).nodes
    val world = screenToWorld(point)
    fun matches(id: String) = id in details.nodes &&
        placed[id]?.let { !it.bounds.isEmpty && DiagramNodePainter.detailBounds(it.bounds).contains(world) } == true
    return hoveredNodeId?.takeIf(::matches) ?: currentNodeId?.takeIf(::matches)
}

internal fun UnderstandingDiagram.actionAvailability() = DiagramActionAvailability(
    copyCallbacks.isNotEmpty(), questionCallbacks.isNotEmpty(), noteCallbacks.isNotEmpty(),
    addNoteCallbacks.isNotEmpty(),
)

/** 注释预览放在气泡下方，使气泡仍可点击固定预览。 */
internal fun UnderstandingDiagram.notePopupAnchor(point: Point): Point {
    val node = noteActionAt(point)?.let((transition.frame ?: layout).nodes::get) ?: return Point(point)
    val bounds = DiagramNodePainter.noteBounds(node.bounds)
    return Point(
        (width / 2.0 + (bounds.x - centerX) * zoom).toInt(),
        (height / 2.0 + (bounds.maxY - centerY) * zoom).toInt() + 6,
    )
}

internal fun UnderstandingDiagram.clusterEditAt(point: Point): String? {
    val world = screenToWorld(point)
    return (transition.frame ?: layout).clusters.firstOrNull {
        (it.id == overlays.titles.hovered || it.id == overlays.titles.focused) && DiagramClusterText.editBounds(it).contains(world)
    }?.id
}

internal fun UnderstandingDiagram.clusterQuestionAt(point: Point): String? {
    val world = screenToWorld(point)
    return (transition.frame ?: layout).clusters.firstOrNull { it.id in questionClusterIds &&
        (it.id == overlays.titles.hovered || it.id == overlays.titles.focused) && DiagramClusterText.questionBounds(it).contains(world) }?.id
}
