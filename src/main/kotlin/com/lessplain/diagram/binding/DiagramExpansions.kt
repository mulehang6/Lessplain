package com.lessplain.diagram.binding

import com.google.gson.Gson
import com.intellij.openapi.ide.CopyPasteManager
import com.lessplain.core.graph.GraphHierarchyEntry
import com.lessplain.core.graph.QuestionCanvas
import com.lessplain.diagram.UnderstandingDiagram
import com.lessplain.ide.UnderstandingService
import com.lessplain.model.ExpansionRef
import com.lessplain.model.UnderstandingRecord
import com.lessplain.ui.components.popup.NativeMenuItem
import java.awt.datatransfer.StringSelection

/** 组合画布的前缀 ID 只参与命中测试，存储和复制始终使用原回答的记录与入口。 */
internal class DiagramExpansions(private val diagram: UnderstandingDiagram) {
    private var destinations = emptyMap<String, Int>()
    private var open: (Int) -> Unit = {}
    private var nodes = emptyMap<String, NativeMenuItem>()
    private var edges = emptyMap<String, NativeMenuItem>()
    var available = emptySet<String>()
        private set
    val enabled get() = nodes.keys
    var selectedEdge: String? = null
    fun node(id: String) = nodes[id]
    fun edge(id: String) = edges[id]

    fun bind(
        service: UnderstandingService,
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
        val existing = mutableSetOf<String>()
        fun action(local: String, parent: UnderstandingRecord, kind: String, id: String): NativeMenuItem? {
            val childId = targets[Triple(parent.id, kind, id)]
            val isEdge = kind == "edge"
            if (childId != null) {
                if (!isEdge) existing += local
                return NativeMenuItem(if (isEdge) "进入连线子图" else "进入子图") {
                    // 弹出菜单显示期间层级可能刷新，按子图身份重新查找当前位置。
                    val index = destinations[childId]
                    if (!diagram.disposed && index != null) {
                        selectedEdge = local.takeIf { isEdge }
                        val route = diagram.routeNavigation
                        if (!isEdge && route != null && route.explorer.currentNodeId != local) {
                            route.synchronize(local, null, centerNode = false)
                        }
                        open(index)
                    }
                }
            }
            if (service.readOnly) return null
            return NativeMenuItem(if (isEdge) "复制连线展开请求" else "复制展开请求") {
                if (!diagram.disposed) {
                    val path = diagram.routeNavigation?.explorer?.path.orEmpty()
                    val actual = if (canvas == null) path.toList() else path.mapNotNull { key ->
                        canvas.edgeSources[key]?.takeIf { it.record.id == parent.id }?.edgeId
                    }
                    copyRequest(service, parent, ExpansionRef(parent.id, parent.revision, kind, id), actual)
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
        available = existing
        diagram.repaint()
    }

    private fun copyRequest(service: UnderstandingService, parent: UnderstandingRecord, origin: ExpansionRef, path: List<String>) {
        val node = parent.graph.nodes.singleOrNull { origin.kind == "node" && it.id == origin.id }
        val edge = parent.graph.edges.singleOrNull { origin.kind == "edge" && it.id == origin.id }
        val anchor = node?.let { service.selectedAnchor(parent, it) }
        val task = service.readBackground({
            val context = service.core.captureContext(parent.id, node?.id, anchor, path, expandFrom = origin)
            Gson().toJson(mapOf(
                "request" to "用 Lessplain 展开此入口，先核对父图版本，已有子图时直接读回。不要创建追问。",
                "question" to parent.question, "contextId" to context.token, "expandFrom" to origin,
                "nodeLabel" to node?.label, "edge" to edge, "staticPath" to context.staticPath,
            ))
        }) { result ->
            if (!diagram.disposed) result.onSuccess {
                CopyPasteManager.getInstance().setContents(StringSelection(it))
                service.contentActions.notifyQuestionCopy("已复制展开请求，请粘贴给 Agent。尚未发送。", false)
            }.onFailure { service.storageFailed(it, "未能复制展开请求，请核对原图") }
        }
        diagram.overlays.own(task)
    }
}
