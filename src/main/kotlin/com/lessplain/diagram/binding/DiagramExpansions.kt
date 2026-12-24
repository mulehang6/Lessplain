package com.lessplain.diagram.binding

import com.lessplain.core.graph.GraphHierarchyEntry
import com.lessplain.core.graph.QuestionCanvas
import com.lessplain.diagram.UnderstandingDiagram
import com.lessplain.model.UnderstandingRecord
import com.lessplain.ui.components.popup.NativeMenuItem

/** 已有子图按原记录和入口查找，组合画布的 ID 只用于交互。 */
internal class DiagramExpansions(private val diagram: UnderstandingDiagram) {
    private var destinations = emptyMap<String, Int>()
    private var open: (Int) -> Unit = {}
    private var nodes = emptyMap<String, NativeMenuItem>()
    private var edges = emptyMap<String, NativeMenuItem>()
    val available get() = nodes.keys
    fun node(id: String) = nodes[id]
    fun edge(id: String) = edges[id]

    fun bind(
        canvas: QuestionCanvas?,
        entries: List<GraphHierarchyEntry>,
        navigate: (Int) -> Unit,
    ) {
        val targets = entries.mapNotNull { entry ->
            val layer = entry.layers.lastOrNull() ?: return@mapNotNull null
            layer.origin?.let { Triple(it.recordId, it.kind, it.id) to layer.recordId }
        }.toMap()
        destinations = entries.mapIndexedNotNull { index, entry ->
            entry.layers.lastOrNull()?.takeIf { it.origin != null }?.let { it.recordId to index }
        }.toMap()
        open = navigate
        fun action(local: String, parent: UnderstandingRecord, kind: String, id: String): NativeMenuItem? {
            val childId = targets[Triple(parent.id, kind, id)] ?: return null
            val isEdge = kind == "edge"
            return NativeMenuItem(if (isEdge) "进入连线子图" else "进入子图") {
                // 弹出菜单显示期间层级可能刷新，按子图身份重新查找当前位置。
                val index = destinations[childId]
                if (!diagram.disposed && index != null) {
                    val route = diagram.routeNavigation
                    if (!isEdge && route != null && route.explorer.currentNodeId != local) {
                        route.synchronize(local, null, centerNode = false)
                    }
                    open(index)
                }
            }
        }
        nodes = buildMap {
            for (node in diagram.record.graph.nodes) {
                if (node.kind == "placeholder") continue
                val source = canvas?.sources?.get(node.id)
                if (canvas != null && source == null) continue
                action(node.id, source?.record ?: diagram.record, "node", source?.nodeId ?: node.id)?.let { put(node.id, it) }
            }
        }
        edges = buildMap {
            for (edge in diagram.record.graph.edges) {
                val source = canvas?.edgeSources?.get(edge.id)
                if (canvas != null && source == null) continue
                action(edge.id, source?.record ?: diagram.record, "edge", source?.edgeId ?: edge.id)?.let { put(edge.id, it) }
            }
        }
        diagram.repaint()
    }
}
