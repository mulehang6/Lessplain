package com.lessplain.diagram.interaction

import com.lessplain.diagram.UnderstandingDiagram
import com.lessplain.diagram.render.DiagramTitleState
import com.lessplain.model.GraphEdge
import com.lessplain.ui.components.popup.NativeMenuItem
import com.lessplain.ui.components.popup.showNativeMenu
import java.awt.Point

/** 画布管理临时覆盖层和反馈，与图布局及浏览状态分开。 */
internal class DiagramOverlayInteraction(private val diagram: UnderstandingDiagram) : AutoCloseable {
    val titles = DiagramTitleState()
    val clusterTargets = mutableMapOf<String, String>()
    private val resources = mutableListOf<AutoCloseable>()
    var anchor = Point()
        private set

    fun own(resource: AutoCloseable) { resources += resource }

    fun moved(point: Point) {
        anchor = point
        val title = diagram.clusterTitleAt(point)
        if (titles.hovered != title) { titles.hovered = title; diagram.repaint() }
    }

    fun exited() { titles.hovered = null }

    fun pressed(point: Point) {
        titles.focused = null
        anchor = point
        titles.pressed = diagram.clusterTitleAt(point)
        diagram.repaint()
    }

    fun released(point: Point, dragged: Boolean) {
        if (!dragged && titles.pressed == diagram.clusterTitleAt(point)) titles.selected = titles.pressed
        titles.pressed = null
        diagram.repaint()
    }

    fun rememberTarget(nodeId: String) {
        diagram.clusterSpecs.firstOrNull { nodeId in it.nodeIds }?.let { clusterTargets[it.id] = nodeId }
    }

    override fun close() {
        resources.asReversed().forEach { it.close() }
        resources.clear()
        clusterTargets.clear()
    }
}

internal fun UnderstandingDiagram.showNodeMenu(nodeId: String, point: Point) {
    overlays.pressed(point)
    showNativeMenu(this, listOf(
        NativeMenuItem("重新选择来路", routeNavigation != null) { routeNavigation?.complete(nodeId) },
        NativeMenuItem("添加注释", addNoteCallbacks.isNotEmpty()) { addNoteCallbacks.toList().forEach { it(nodeId) } },
        NativeMenuItem(if (details.node == nodeId) "收起细节" else "展开细节", nodeId in details.nodes) {
            details.open(nodeId)
        },
        NativeMenuItem("查证据", layers.openEvidence != null && record.graph.nodes.none { it.id == nodeId && it.kind == "concept" }) { layers.openEvidence?.invoke(nodeId) },
        NativeMenuItem("重命名节点", renameNodeCallbacks.isNotEmpty()) { renameNodeCallbacks.toList().forEach { it(nodeId) } },
    ).filter { it.enabled } + listOfNotNull(expansions.node(nodeId)), point)
}

/** 打开连线的右键菜单时，不选择连线或改变阅读路径。 */
internal fun UnderstandingDiagram.showEdgeMenu(edge: GraphEdge, point: Point) {
    val items = buildList {
        edgeNoteAction?.let { action -> add(NativeMenuItem("注释") { action(edge.id, point) }) }
        expansions.edge(edge.id)?.let(::add)
    }
    if (items.isNotEmpty()) showNativeMenu(this, items, point)
}
