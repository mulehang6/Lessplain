package com.lessplain.diagram.binding

import com.lessplain.diagram.UnderstandingDiagram
import com.lessplain.diagram.geometry.LayoutDirection
import com.lessplain.ide.UnderstandingService
import com.lessplain.ide.canvas.GraphLayerKey
import com.lessplain.ide.canvas.GraphViewState
import com.lessplain.ide.canvas.GraphViewStateStore
import com.lessplain.model.BrowseState
import com.lessplain.model.RouteNavigationState

internal fun graphBrowseState(service: UnderstandingService, key: GraphLayerKey): BrowseState? =
    service.graphStates.get(key).browse ?:
        if (key.questionNodeId == null) service.storage.browse(key.recordId) else null

/** 编辑器跳转只属于当前标签页，其余图状态仍按图层共享。 */
internal enum class NavigationStateScope { SHARED, EDITOR_LOCAL }

internal fun UnderstandingDiagram.bindGraphState(
    store: GraphViewStateStore,
    key: GraphLayerKey,
    navigationScope: NavigationStateScope = NavigationStateScope.SHARED,
) {
    val sharedNavigation = navigationScope == NavigationStateScope.SHARED
    if (!sharedNavigation) navigationPinned = true
    applyGraphState(store.get(key), sharedNavigation)
    if (sharedNavigation) onPinChanged { value -> store.update(key) { it.copy(navigationPinned = value) } }
    onAutoFollowChanged { value -> store.update(key) { it.copy(autoFollowNode = value) } }
    onFlowChanged { value -> store.update(key) { it.copy(flowEnabled = value) } }
    onNodePositionsChanged { value ->
        store.update(key) { it.withPositions(activeDirection, value) }
    }
    onLayoutPreferenceChanged { value ->
        store.update(key) { it.copy(layoutPreference = value) }
    }
    bindStateSubscription(store.listen(key) { applyGraphState(it, sharedNavigation) })
}

/** 初次绑定和实时更新应用相同的方向独立状态。 */
private fun UnderstandingDiagram.applyGraphState(state: GraphViewState, sharedNavigation: Boolean) {
    if (sharedNavigation) navigationPinned = state.navigationPinned
    autoFollowNode = state.autoFollowNode
    flowEnabled = state.flowEnabled
    setDirectionState(LayoutDirection.VERTICAL, state.verticalViewport, state.verticalPositions)
    setDirectionState(LayoutDirection.HORIZONTAL, state.horizontalViewport, state.horizontalPositions)
    setLayoutPreference(state.layoutPreference, persist = false)
}

/** 编辑器允许首帧之前显式设置缩放和中心位置。默认的空几何则没有可保存的视口。 */
internal val UnderstandingDiagram.hasViewport: Boolean
    get() = layoutReady || zoom != 1.0 || centerX != layout.bounds.centerX || centerY != layout.bounds.centerY

internal fun saveGraphViewState(
    store: GraphViewStateStore,
    key: GraphLayerKey,
    diagram: UnderstandingDiagram,
    path: List<String>,
    nodeId: String?,
    navigationState: RouteNavigationState? = null,
) {
    if (!diagram.hasViewport) {
        // 切层可能早于首帧。保留已选路径，但不要用尚未排版的空画布覆盖视口或拖动位置。
        store.update(key) { previous ->
            val browse = (previous.browse ?: BrowseState(key.canvasId)).copy(
                nodeId = nodeId, staticPath = path, navigationState = navigationState,
            )
            val state = if (diagram.nodePositions.isEmpty()) previous
                else previous.withPositions(diagram.activeDirection, diagram.nodePositions)
            state.copy(browse = browse, selectedEdge = diagram.expansions.selectedEdge)
        }
        return
    }
    val center = diagram.details.originalCenter ?: diagram.center
    store.update(key) { previous ->
        val browse = BrowseState(key.canvasId, nodeId, path, diagram.details.originalZoom ?: diagram.zoom, center.x, center.y, true, navigationState)
        val ordinary = diagram.layers.perspective == null && diagram.layers.compactIds.isEmpty()
        val state = if (ordinary && (diagram.layoutReady || diagram.nodePositions.isNotEmpty())) {
            previous.withPositions(diagram.activeDirection, diagram.nodePositions)
        } else previous
        state.withViewport(diagram.activeDirection, browse).copy(
            browse = browse,
            folded = diagram.layers.folded.toSet(),
            selectedEdge = diagram.expansions.selectedEdge,
            perspective = diagram.layers.mode.takeUnless { it == com.lessplain.diagram.CanvasLayers.DEFAULT_MODE },
            semanticZoom = diagram.layers.semanticZoom,
        )
    }
}
