package com.lessplain.diagram

import com.intellij.openapi.Disposable
import com.lessplain.core.navigation.StaticExplorer
import com.lessplain.diagram.controls.DiagramHeader
import com.lessplain.diagram.controls.DiagramHierarchyItem
import com.lessplain.diagram.controls.DiagramSourceStatus
import com.lessplain.diagram.controls.UnderstandingDiagramControls
import com.lessplain.diagram.geometry.LayoutDirection
import com.lessplain.diagram.geometry.PlacedCluster
import com.lessplain.diagram.geometry.UnderstandingGraphLayout
import com.lessplain.diagram.interaction.*
import com.lessplain.diagram.layout.DiagramLayoutCoordinator
import com.lessplain.diagram.layout.LayoutView
import com.lessplain.diagram.layout.ManualLayout
import com.lessplain.diagram.layout.cache.directionFor
import com.lessplain.diagram.layout.layoutUnderstandingClusters
import com.lessplain.diagram.layout.layoutUnderstandingGraph
import com.lessplain.diagram.render.DiagramNodeAction
import com.lessplain.diagram.viewport.DiagramTransition
import com.lessplain.diagram.viewport.UnderstandingCameraMotion
import com.lessplain.diagram.viewport.advanceCamera
import com.lessplain.diagram.viewport.advanceFlow
import com.lessplain.diagram.viewport.applyPendingClusterFocus
import com.lessplain.diagram.viewport.centerOnNode
import com.lessplain.diagram.viewport.initializeViewport
import com.lessplain.diagram.viewport.moveCameraTo
import com.lessplain.diagram.viewport.repaintGraphArea
import com.lessplain.diagram.viewport.restoreViewport
import com.lessplain.diagram.viewport.updateTimer
import com.lessplain.ide.canvas.GraphLayoutPreference
import com.lessplain.ide.canvas.GraphNodePosition
import com.lessplain.model.BrowseState
import com.lessplain.model.UnderstandingRecord
import com.lessplain.model.graph.DiagramCluster
import com.lessplain.model.graph.branchNodeIds
import com.lessplain.ui.components.CanvasUiFonts
import java.awt.Dimension
import java.awt.Graphics
import java.awt.event.MouseEvent
import java.awt.geom.Point2D
import java.awt.geom.Rectangle2D
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.Timer
import javax.swing.ToolTipManager
import kotlin.math.max
import kotlin.math.min

/** 工具窗口和编辑器共用的单张图表面。 */
internal class UnderstandingDiagram(
    internal val record: UnderstandingRecord,
    internal val initialState: BrowseState?,
    internal val clusterSpecs: List<DiagramCluster> = emptyList(),
    layoutComputer: (LayoutDirection) -> UnderstandingGraphLayout = { direction ->
        if (clusterSpecs.isEmpty()) layoutUnderstandingGraph(record.graph, direction)
        else layoutUnderstandingClusters(record.graph, clusterSpecs, direction)
    },
) : JPanel(), Disposable {
    internal var layout = UnderstandingGraphLayout(emptyMap(), emptyList(),
        Rectangle2D.Double(0.0, 0.0, 220.0, 72.0))
    internal val layers = CanvasLayers(this)
    internal val transition = DiagramTransition(this)
    internal val details = com.lessplain.diagram.detail.DetailFan(this)
    internal val minimap by lazy { DiagramMinimap(this) }
    private val layoutCoordinator = DiagramLayoutCoordinator({ (direction, groups, expansion, folded) ->
        when {
            expansion == null && groups == null && folded.isEmpty() -> layoutComputer(direction)
            groups == null && clusterSpecs.isEmpty() -> layoutUnderstandingGraph(record.graph, direction, expansion)
            else -> layoutUnderstandingClusters(record.graph, groups ?: clusterSpecs, direction, expansion, folded)
        }
    }, ::onLayoutResult)
    private var reframing = false
    internal fun reframe() {
        reframing = true
        requestLayout()
    }
    internal var layoutReady = false
        private set
    internal var layoutRequestPending = false
        private set
    internal val layoutBusy: Boolean get() = layoutCoordinator.busy
    internal var layoutFailure: String? = null
        private set
    internal var activeDirection = LayoutDirection.VERTICAL
        private set
    var layoutPreference = GraphLayoutPreference.AUTO
        private set
    internal val manual = ManualLayout(this, layoutCoordinator) { layoutFailure = it.message ?: it.javaClass.simpleName }
    internal val directionViewports = mutableMapOf<LayoutDirection, BrowseState>()
    private var preferenceChanged: ((GraphLayoutPreference) -> Unit)? = null
    internal val nodePositions get() = manual.positions
    private var nodePositionsChanged: ((Map<String, GraphNodePosition>) -> Unit)? = null
    internal val callbacks = mutableSetOf<(String) -> Unit>()
    internal val questionCallbacks = mutableSetOf<(String) -> Unit>()
    internal val clusterCallbacks = mutableSetOf<(String) -> Unit>()
    internal val copyCallbacks = mutableSetOf<(String) -> Unit>()
    internal val addNoteCallbacks = mutableSetOf<(String) -> Unit>()
    internal var edgeNoteAction: ((String, java.awt.Point) -> Unit)? = null
    internal val renameNodeCallbacks = mutableSetOf<(String) -> Unit>()
    internal val edgeLabelCallbacks = mutableSetOf<(String) -> Unit>()
    internal val noteCallbacks = mutableSetOf<(String, java.awt.Component, java.awt.Point) -> Unit>()
    internal val originCallbacks = mutableSetOf<(String) -> Unit>()
    internal var questionClusterIds = emptySet<String>()
    internal val titleCallbacks = mutableSetOf<(String) -> Unit>()
    internal var questionCounts = emptyMap<String, Int>()
    internal var pendingNoteCounts = emptyMap<String, Int>()
    internal var draftNoteNodes = emptySet<String>()
    internal val nodeIds = record.graph.nodes.mapTo(hashSetOf()) { it.id }
    internal val branchIds = record.graph.branchNodeIds()
    internal val startIds = record.graph.nodes.filter { "start" in it.flowRoles }.mapTo(hashSetOf()) { it.id }
    internal val endIds = record.graph.nodes.filter { "end" in it.flowRoles }.mapTo(hashSetOf()) { it.id }
    internal var hoveredNodeId: String? = null
    internal var hoveredAction: DiagramNodeAction? = null
    internal val expansions = com.lessplain.diagram.binding.DiagramExpansions(this)
    internal val overlays = DiagramOverlayInteraction(this)
    internal var selectedNodeId = initialState?.nodeId ?: record.graph.nodes.firstOrNull()?.id
    internal var currentNodeId = selectedNodeId
    internal val routeEdgeIds get() = pathHighlights.routeEdgeIds
    internal val pathHighlights = DiagramPathHighlights(this, record.graph)
    /** 所有高亮边使用相同的流动绘制方式和重绘规则。 */
    internal val highlightedEdgeIds: Set<String> get() = pathHighlights.highlightedEdgeIds
    internal var choiceTargets = emptySet<String>()
    internal val routeChoice = DiagramRouteChoiceState()
    private var choicePhase = 0f
    internal var copiedNodeId: String? = null
    private var previousStep: (() -> Unit)? = null
    private var nextStep: (() -> Unit)? = null
    internal var flowPhase = 0f
    internal var animateFlow = true
    internal var initializedViewport = false
    internal var pendingCenterNodeId: String? = null
    internal var pendingFocusClusterId: String? = null
    internal var disposed = false
    private var internalZoom = 1.0
    private var pinChanged: ((Boolean) -> Unit)? = null
    private var followChanged: ((Boolean) -> Unit)? = null
    private var flowChanged: ((Boolean) -> Unit)? = null
    private var viewportChanged: (() -> Unit)? = null
    private var stateSubscription: AutoCloseable? = null

    internal val header = DiagramHeader(if (record.parentId == null || record.expandFrom != null || clusterSpecs.isEmpty()) record.displayTitle ?: record.question
        else "节点追问 · ${record.question}")
    internal val sourceStatus = DiagramSourceStatus()
    val jComponent: JComponent get() = this
    val center: Point2D.Double get() = Point2D.Double(centerX, centerY)
    var centerX: Double = layout.bounds.centerX
        internal set
    var centerY: Double = layout.bounds.centerY
        internal set
    internal var hasPainted = false
    internal val cameraMotion = UnderstandingCameraMotion(centerX, centerY)
    var zoom: Double
        get() = internalZoom
        set(value) {
            if (!value.isFinite()) return
            internalZoom = value.coerceIn(MIN_ZOOM, MAX_ZOOM)
            if (layoutReady && layers.semanticZoom) layers.updateLayout()
            if (layoutReady) minimap.arrange()
            repaint()
            queueViewportSave()
        }
    var flowEnabled: Boolean
        get() = animateFlow
        set(value) {
            if (animateFlow == value) return
            animateFlow = value
            updateTimer()
            repaint()
            flowChanged?.invoke(value)
            controls.refreshBehavior()
        }
    var navigationPinned: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            pinChanged?.invoke(value)
            controls.refreshBehavior()
        }
    var autoFollowNode: Boolean = true
        set(value) {
            if (field == value) return
            field = value
            if (value) currentNodeId?.let(::centerOnNode)
            else {
                cameraTimer.stop()
                pendingCenterNodeId = null
            }
            followChanged?.invoke(value)
            controls.refreshBehavior()
        }

    internal val flowTimer = Timer(45) { advanceFlow() }
    internal val choiceTimer = Timer(80) {
        choicePhase += 0.16f
        choiceTargets.mapNotNull { layout.nodes[it]?.bounds }.forEach(::repaintGraphArea)
    }
    internal val copyTimer = Timer(1800) { copiedNodeId = null; repaint() }.apply { isRepeats = false }
    internal val cameraTimer = Timer(16) { advanceCamera() }
    internal val clusterCount: Int = clusterSpecs.size +
        if (record.graph.nodes.any { node -> clusterSpecs.none { node.id in it.nodeIds } }) 1 else 0
    internal val controls = UnderstandingDiagramControls(this)
    internal var routeNavigation: DiagramRouteNavigation? = null
    internal val clusters: List<PlacedCluster> get() = layout.clusters

    fun setStepActions(previous: (() -> Unit)?, next: (() -> Unit)?) {
        previousStep = previous
        nextStep = next
        controls.updateSteps(previous != null, next != null)
    }

    fun setStepAvailability(hasPrevious: Boolean, hasNext: Boolean) {
        controls.updateStepAvailability(hasPrevious, hasNext)
    }

    fun setHierarchy(items: List<DiagramHierarchyItem>, onNavigate: (Int) -> Unit) {
        controls.setHierarchy(items, onNavigate)
        revalidate()
        repaint()
    }

    fun setNodePositions(positions: Map<String, GraphNodePosition>) = manual.update(positions)

    fun onNodePositionsChanged(callback: (Map<String, GraphNodePosition>) -> Unit) {
        nodePositionsChanged = callback
    }

    internal fun commitNodePositions() {
        manual.finish()
        nodePositionsChanged?.invoke(nodePositions)
    }

    fun arrangeNodes() {
        if (!layoutReady) { requestLayout(); return }
        if (nodePositions.isNotEmpty()) {
            setNodePositions(emptyMap())
            nodePositionsChanged?.invoke(emptyMap())
        }
        layoutFailure = null
        requestGeometry(activeDirection)
        repaint()
    }

    fun setLayoutPreference(value: GraphLayoutPreference, persist: Boolean = true) {
        if (layoutPreference == value) return
        if (persist && layoutReady) viewportChanged?.invoke()
        layoutPreference = value
        if (persist) preferenceChanged?.invoke(value)
        controls.refreshBehavior()
        requestLayout()
    }
    fun onLayoutPreferenceChanged(callback: (GraphLayoutPreference) -> Unit) {
        preferenceChanged = callback
    }

    fun setDirectionState(direction: LayoutDirection, viewport: BrowseState?,
        positions: Map<String, GraphNodePosition>) {
        val viewportChanged = viewport != null && directionViewports[direction] != viewport
        if (viewport != null) directionViewports[direction] = viewport
        manual.remember(direction, positions)
        if (layers.perspective == null && layoutReady && activeDirection == direction) {
            setNodePositions(positions)
            if (details.originalCenter == null && viewportChanged && initializedViewport &&
                (zoom != viewport.zoom || centerX != viewport.panX || centerY != viewport.panY)) {
                restoreViewport(viewport, persist = false)
            }
        }
    }

    fun retryLayout() { requestLayout() }

    internal fun requestLayout() {
        if (disposed) return
        layoutRequestPending = true
        if (width <= 0 || height <= 0) return
        layoutRequestPending = false
        layoutFailure = null
        requestGeometry(layoutPreference.directionFor(width))
        repaint()
    }

    private fun requestGeometry(direction: LayoutDirection) {
        layoutCoordinator.request(LayoutView(direction, layers.perspective, details.size, layers.compactIds))
    }

    private fun onLayoutResult(direction: LayoutDirection, result: Result<UnderstandingGraphLayout>) {
        result.onSuccess { computed ->
            val before = transition.frame ?: layout
            val animate = reframing && layoutReady
            val previousZoom = zoom * transition.zoomFactor
            activeDirection = direction
            layoutReady = true
            manual.install(computed)
            if (details.place()) {
                reframing = layoutBusy
                initializedViewport = true
            } else if (reframing && initializedViewport) {
                reframing = false
                if (!layers.restoreHeader(before)) currentNodeId?.let(::centerOnNode)
            } else if (!initializedViewport) {
                reframing = false
                if (width > 0 && height > 0) initializeViewport()
            } else {
                directionViewports[activeDirection]?.let { restoreViewport(it, persist = false) }
                    ?: currentNodeId?.let(::centerOnNode)
            }
            if (animate) transition.start(before, layout, previousZoom) else {
                transition.stop()
                transition.arrive()
            }
            layers.layoutChanged?.invoke()
            if (layers.semanticZoom) layers.updateLayout()
            controls.refreshClusters()
            minimap.arrange()
            if (choiceTargets.isNotEmpty()) setChoiceTargets(choiceTargets)
            applyPendingClusterFocus()
            repaint()
        }.onFailure { failure ->
            if (details.node != null) details.dismiss()
            layoutFailure = failure.message ?: failure.javaClass.simpleName
            repaint()
        }
    }

    internal fun previousStep() { previousStep?.invoke() }
    internal fun nextStep() { nextStep?.invoke() }
    fun onPinChanged(callback: (Boolean) -> Unit) { pinChanged = callback }
    fun onAutoFollowChanged(callback: (Boolean) -> Unit) { followChanged = callback }
    fun onFlowChanged(callback: (Boolean) -> Unit) { flowChanged = callback }
    fun onViewportChanged(callback: () -> Unit) { viewportChanged = callback }
    fun bindStateSubscription(subscription: AutoCloseable) { stateSubscription = subscription }

    private val viewportSaveTimer = Timer(200) { viewportChanged?.invoke() }.apply { isRepeats = false }
    private val uiFonts = CanvasUiFonts(listOf(this)) {
        if (!disposed) {
            header.refreshAppearance()
            layoutCoordinator.invalidateMeasurements()
            doLayout()
            requestLayout()
            repaint()
        }
    }
    internal fun cancelViewportSave() { viewportSaveTimer.stop() }
    internal fun queueViewportSave() {
        if (viewportChanged != null) viewportSaveTimer.restart()
    }

    fun setChoiceTargets(targets: Set<String>) {
        choiceTargets = targets.filterTo(mutableSetOf()) { it in nodeIds }
        updateTimer()
        if (autoFollowNode && choiceTargets.isNotEmpty() && width > 0 && height > 0) {
            val bounds = Rectangle2D.Double()
            val candidates = (choiceTargets + listOfNotNull(currentNodeId)).mapNotNull { layout.nodes[it]?.bounds }
            candidates.firstOrNull()?.let(bounds::setRect)
            candidates.drop(1).forEach(bounds::add)
            val targetZoom = min((width - 64.0) / max(bounds.width, 1.0),
                (height - controls.height - 72.0) / max(bounds.height, 1.0)).coerceIn(MIN_ZOOM, MAX_ZOOM)
            if (targetZoom < zoom) zoom = targetZoom
            moveCameraTo(bounds.centerX, bounds.centerY)
        }
        repaint()
    }

    fun showCopied(nodeId: String) {
        copiedNodeId = nodeId
        copyTimer.restart()
        repaint()
    }

    init {
        setLayout(null)
        add(header)
        add(sourceStatus)
        add(controls.sourceRepair)
        add(controls)
        add(controls.sideControls)
        add(controls.previousButton)
        add(controls.nextButton)
        add(controls.routeButton)
        add(controls.stepBackground)
        add(minimap)
        add(layers)
        isOpaque = true
        isFocusable = true
        ToolTipManager.sharedInstance().registerComponent(this)
        preferredSize = Dimension(520, 360)
        getAccessibleContext().accessibleName = "理解图"
        getAccessibleContext().accessibleDescription = "方向键选择节点，Ctrl+C 复制来源，Enter 查看追问"
        installDiagramInteractions()
        if (record.graph.nodes.isNotEmpty()) {
            val explorer = StaticExplorer(record.graph, initialState?.staticPath.orEmpty(), initialState?.nodeId,
                initialState?.navigationState)
            pathHighlights.showNavigation(explorer.navigationState, explorer.currentNodeId, centerNode = false)
        }
    }

    override fun getToolTipText(event: MouseEvent) = diagramTooltip(event)

    internal fun retryFailedLayout(): Boolean {
        if (layoutFailure == null) return false
        retryLayout()
        return true
    }

    override fun doLayout() {
        controls.arrange(width)
        header.arrange(width, controls.bounds, controls.components.first().height)
        controls.arrangeSide(width, height)
        controls.arrangeSteps(width, height)
        layers.setBounds(0, 0, width, height)
        minimap.arrange()
        super.doLayout()
    }

    fun onNodeSelected(callback: (String) -> Unit): AutoCloseable = callbacks.subscribe(callback)
    fun onQuestionBadgeClicked(callback: (String) -> Unit): AutoCloseable = questionCallbacks.subscribe(callback)
    fun onClusterSelected(callback: (String) -> Unit): AutoCloseable = clusterCallbacks.subscribe(callback)
    fun onCopyNodeContext(callback: (String) -> Unit): AutoCloseable = copyCallbacks.subscribe(callback)
    fun onAddNodeNote(callback: (String) -> Unit): AutoCloseable = addNoteCallbacks.subscribe(callback)
    fun onNoteBadgeClicked(callback: (String, java.awt.Component, java.awt.Point) -> Unit): AutoCloseable = noteCallbacks.subscribe(callback)
    fun onRenameNode(callback: (String) -> Unit): AutoCloseable = renameNodeCallbacks.subscribe(callback)
    fun onEdgeLabelEdit(callback: (String) -> Unit): AutoCloseable = edgeLabelCallbacks.subscribe(callback)
    fun onClusterTitleEdit(callback: (String) -> Unit): AutoCloseable = titleCallbacks.subscribe(callback)

    private fun <T> MutableSet<T>.subscribe(callback: T): AutoCloseable {
        add(callback)
        return AutoCloseable { remove(callback) }
    }

    fun setPendingNoteCounts(counts: Map<String, Int>) {
        pendingNoteCounts = validNodeCounts(counts)
        repaint()
    }

    fun setQuestionCounts(counts: Map<String, Int>) {
        questionCounts = validNodeCounts(counts)
        repaint()
    }

    private fun validNodeCounts(counts: Map<String, Int>): Map<String, Int> =
        counts.filter { (id, count) -> id in nodeIds && count > 0 }

    override fun paintComponent(graphics: Graphics) {
        super.paintComponent(graphics)
        paintDiagram(graphics, choicePhase)
        hasPainted = true
    }

    override fun dispose() {
        disposed = true
        transition.stop()
        details.close()
        layers.closeDock?.invoke()
        ToolTipManager.sharedInstance().unregisterComponent(this)
        routeNavigation?.close()
        overlays.close()
        header.close()
        controls.dispose()
        uiFonts.close()
        manual.close()
        layoutCoordinator.close()
        flowTimer.stop()
        choiceTimer.stop()
        copyTimer.stop()
        cameraTimer.stop()
        viewportSaveTimer.stop()
        stateSubscription?.close()
        stateSubscription = null
        pinChanged = null
        followChanged = null
        flowChanged = null
        viewportChanged = null
        nodePositionsChanged = null
        preferenceChanged = null
        callbacks.clear()
        questionCallbacks.clear()
        clusterCallbacks.clear()
        copyCallbacks.clear()
        addNoteCallbacks.clear()
        edgeNoteAction = null
        renameNodeCallbacks.clear()
        edgeLabelCallbacks.clear()
        noteCallbacks.clear()
        draftNoteNodes = emptySet()
        originCallbacks.clear(); questionClusterIds = emptySet()
        titleCallbacks.clear()
    }

    companion object {
        internal const val MIN_ZOOM = 0.02
        internal const val MAX_ZOOM = 4.0
        internal const val DASH_CYCLE = 20f
    }
}
