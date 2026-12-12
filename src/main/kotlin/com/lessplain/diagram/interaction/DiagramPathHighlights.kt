package com.lessplain.diagram.interaction

import com.lessplain.core.RouteGraph
import com.lessplain.core.UpstreamPathResolver
import com.lessplain.core.UpstreamRoutes
import com.lessplain.diagram.UnderstandingDiagram
import com.lessplain.model.RouteNavigationState
import com.lessplain.model.UnderstandingGraph

/** 使上游聚焦和已选路径高亮与图导航保持同步。 */
internal class DiagramPathHighlights(
    private val diagram: UnderstandingDiagram,
    private val graph: UnderstandingGraph,
) {
    private var routeGraph = RouteGraph(graph, emptyMap())
    private var routes = UpstreamRoutes(routeGraph)
    private var upstream = UpstreamPathResolver(routeGraph)
    var upstreamEdgeIds = emptySet<String>()
        private set

    /** 与逐步阅读和源码导航使用相同的记录边界。 */
    fun configureScopes(scopes: Map<String, String>) {
        routeGraph = RouteGraph(graph, scopes)
        routes = UpstreamRoutes(routeGraph)
        upstream = UpstreamPathResolver(routeGraph)
    }

    /** 浏览状态分别保存点击前缀的上游并集和已选择的后缀。 */
    fun showNavigation(state: RouteNavigationState, nodeId: String, centerNode: Boolean) {
        if (nodeId !in diagram.nodeIds) return
        upstreamEdgeIds = upstream.edgeIdsTo(state.prefixNodeId)
        diagram.routeEdgeIds = state.selectedEdgeIds.toSet()
        select(nodeId, centerNode)
    }

    fun clearSelection() {
        upstreamEdgeIds = emptySet()
        diagram.routeEdgeIds = emptySet()
        diagram.currentNodeId = null
        diagram.repaint()
    }

    private fun select(nodeId: String, centerNode: Boolean) {
        diagram.layers.reveal(nodeId)
        diagram.currentNodeId = nodeId
        diagram.selectedNodeId = nodeId
        if (centerNode && diagram.autoFollowNode) diagram.centerOnNode(nodeId)
        diagram.updateTimer()
        diagram.repaint()
    }

    fun focus(nodeId: String, notify: Boolean) {
        if (nodeId !in diagram.nodeIds) return
        if (notify && diagram.routeNavigation?.selectCandidate(nodeId) == true) return
        if (!notify && nodeId == diagram.currentNodeId) return
        diagram.overlays.rememberTarget(nodeId)
        if (notify && diagram.routeNavigation != null) diagram.callbacks.toList().forEach { it(nodeId) }
        else {
            diagram.routeEdgeIds = emptySet()
            upstreamEdgeIds = routes.edgesTo(nodeId)
            select(nodeId, centerNode = true)
            if (notify) diagram.callbacks.toList().forEach { it(nodeId) }
        }
    }
}

internal fun UnderstandingDiagram.selectUnderstandingNode(nodeId: String) =
    pathHighlights.focus(nodeId, notify = false)

internal fun UnderstandingDiagram.selectUnderstandingNode(nodeId: String, notify: Boolean) =
    pathHighlights.focus(nodeId, notify)
