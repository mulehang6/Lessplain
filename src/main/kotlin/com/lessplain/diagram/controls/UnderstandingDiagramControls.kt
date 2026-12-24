package com.lessplain.diagram.controls

import com.intellij.openapi.util.text.HtmlChunk
import com.lessplain.diagram.UnderstandingDiagram
import com.lessplain.diagram.controls.popup.DiagramBehaviorPopup
import com.lessplain.diagram.controls.popup.DiagramHierarchyPopup
import com.lessplain.diagram.controls.popup.NavigationMenu
import com.lessplain.diagram.render.GraphControlIcon
import com.lessplain.diagram.render.GraphControlIconKind
import com.lessplain.diagram.viewport.fitContent
import com.lessplain.diagram.viewport.focusCluster
import java.awt.Dimension
import javax.swing.AbstractButton
import javax.swing.Icon
import javax.swing.JButton
import javax.swing.JComponent

/** 与图表在同一 Swing 图层绘制的紧凑控件。 */
internal data class DiagramHierarchyItem(
    val title: String,
    val depth: Int,
    val targetIndex: Int,
    val current: Boolean,
)

internal class UnderstandingDiagramControls(private val diagram: UnderstandingDiagram) : DiagramToolbar() {
    private val zoomIn = button(GraphControlIcon(GraphControlIconKind.ZOOM_IN), "放大") { diagram.zoom *= 1.2 }
    private val zoomOut = button(GraphControlIcon(GraphControlIconKind.ZOOM_OUT), "缩小") { diagram.zoom /= 1.2 }
    private val fit = button(GraphControlIcon(GraphControlIconKind.FIT), "显示全图") { diagram.fitContent() }
    private val arrangeNodes = button(GraphControlIcon(GraphControlIconKind.ARRANGE), "一键整理节点") { diagram.arrangeNodes() }
    val pendingQuestions = PendingQuestionControl()
    private var retryCounts: (() -> Unit)? = null
    internal val countsRetry = button(com.intellij.icons.AllIcons.Actions.Refresh, "重新读取批注") { retryCounts?.invoke() }.apply {
        isVisible = false
    }

    fun showCountsFailure(failure: Throwable?, retry: (() -> Unit)? = null) {
        retryCounts = retry
        countsRetry.isVisible = failure != null
        countsRetry.toolTipText = HtmlChunk.text("批注读取失败：${failure?.message.orEmpty()}；点击重试").toString()
        arrangeSide(diagram.width, diagram.height)
        diagram.repaint()
    }
    private val clusterNav: JButton = button(GraphControlIcon(GraphControlIconKind.CLUSTERS), "跳转到分组") { showClusterMenu() }
    private val hierarchy: JButton = button(GraphControlIcon(GraphControlIconKind.HIERARCHY), "查看层级") { hierarchyPopup.toggle() }
    private val behavior = button(GraphControlIcon(GraphControlIconKind.MORE), "画布行为") { showBehaviorMenu() }
    private val behaviorPopup = DiagramBehaviorPopup(diagram, behavior)
    val sideControls = DiagramToolbar()
    val stepBackground = object : DiagramToolbar() {
        override fun contains(x: Int, y: Int) = false
    }
    private var hierarchyItems = emptyList<DiagramHierarchyItem>()
    private var onNavigateHierarchy: ((Int) -> Unit)? = null
    private val clusterPopup = DiagramHierarchyPopup(clusterNav, ::clusterItems, NavigationMenu.CLUSTERS) { index ->
        diagram.clusters.getOrNull(index)?.let { diagram.focusCluster(it.id) }
    }
    private val hierarchyPopup = DiagramHierarchyPopup(hierarchy, { hierarchyItems }) { onNavigateHierarchy?.invoke(it) }
    val previousButton = button(GraphControlIcon(GraphControlIconKind.PREVIOUS), "上一步") { diagram.previousStep() }
    val nextButton = button(GraphControlIcon(GraphControlIconKind.NEXT), "下一步") { diagram.nextStep() }
    private var routeAction: (() -> Unit)? = null
    val routeButton = button(GraphControlIcon(GraphControlIconKind.COMPLETE_ROUTE), "补全来路") { routeAction?.invoke() }.apply {
        isVisible = false
    }
    private var repairAction: (() -> Unit)? = null
    val sourceRepair = button(GraphControlIcon(GraphControlIconKind.COPY), "复制更新上下文") { repairAction?.invoke() }.apply { isVisible = false }

    fun showSourceRepair(action: (() -> Unit)?) {
        repairAction = action
        sourceRepair.isVisible = action != null
        arrangeSteps(diagram.width, diagram.height)
        diagram.repaint()
    }

    private val buttons: List<AbstractButton> = listOf(zoomIn, zoomOut, fit, arrangeNodes)

    init {
        isOpaque = false
        buttons.forEach(::add)
        sideControls.add(pendingQuestions.button)
        sideControls.add(countsRetry)
        sideControls.add(clusterNav)
        sideControls.add(hierarchy)
        sideControls.add(behavior)
        clusterNav.isVisible = diagram.clusterCount > 1
        hierarchy.isVisible = false
        previousButton.isVisible = false
        nextButton.isVisible = false
    }

    fun updateSteps(hasPrevious: Boolean, hasNext: Boolean) {
        previousButton.isVisible = hasPrevious
        nextButton.isVisible = hasNext
        arrangeSteps(diagram.width, diagram.height)
        diagram.repaint()
    }

    fun refreshClusters() {
        clusterPopup.close()
        clusterNav.isVisible = diagram.clusters.size > 1
        arrangeSide(diagram.width, diagram.height)
    }

    fun updateStepAvailability(hasPrevious: Boolean, hasNext: Boolean) {
        previousButton.isEnabled = previousButton.isVisible && hasPrevious
        nextButton.isEnabled = nextButton.isVisible && hasNext
    }

    fun updateRoute(visible: Boolean, choosing: Boolean, notice: String?, action: (() -> Unit)?) {
        routeAction = action
        val label = if (choosing) "取消选路" else "补全来路"
        routeButton.icon = GraphControlIcon(if (choosing) GraphControlIconKind.CANCEL_ROUTE else GraphControlIconKind.COMPLETE_ROUTE)
        routeButton.accessibleContext.accessibleName = label
        routeButton.toolTipText = HtmlChunk.text("$label：${notice ?: if (choosing) "点击候选节点选择路线，Esc 取消" else "有多条可达路径，选择一条来路"}").toString()
        routeButton.isVisible = visible && action != null
        arrangeSteps(diagram.width, diagram.height)
        diagram.repaint()
    }

    fun setHierarchy(items: List<DiagramHierarchyItem>, navigate: (Int) -> Unit) {
        if (hierarchyItems != items) hierarchyPopup.close()
        hierarchyItems = items
        onNavigateHierarchy = navigate
        hierarchy.isVisible = items.size > 1
        arrangeSide(diagram.width, diagram.height)
    }

    fun arrange(availableWidth: Int) {
        val columns = if (availableWidth >= 160) 4 else if (availableWidth >= 96) 2 else 1
        val visible = buttons
        val rows = (visible.size + columns - 1) / columns
        setBounds(12, 12, columns * BUTTON_SIZE + (columns - 1) * GAP, rows * BUTTON_SIZE + (rows - 1) * GAP)
        visible.forEachIndexed { index, button ->
            button.setBounds((index % columns) * (BUTTON_SIZE + GAP), (index / columns) * (BUTTON_SIZE + GAP),
                BUTTON_SIZE, BUTTON_SIZE)
        }
    }

    fun arrangeSide(availableWidth: Int, availableHeight: Int) {
        val visible = listOf(countsRetry, pendingQuestions.button, clusterNav, hierarchy, behavior).filter { it.isVisible }
        val panelHeight = visible.size * BUTTON_SIZE + (visible.size - 1) * GAP
        val minTop = y + height + GAP
        val maxTop = (availableHeight - INSET - BUTTON_SIZE - GAP - panelHeight).coerceAtLeast(0)
        val top = ((availableHeight - panelHeight) / 2).coerceAtLeast(minTop).coerceAtMost(maxTop)
        sideControls.setBounds((availableWidth - INSET - BUTTON_SIZE).coerceAtLeast(0), top,
            BUTTON_SIZE, panelHeight)
        visible.forEachIndexed { index, button ->
            button.setBounds(0, index * (BUTTON_SIZE + GAP), BUTTON_SIZE, BUTTON_SIZE)
        }
    }

    fun arrangeSteps(availableWidth: Int, availableHeight: Int) {
        val bottom = (availableHeight - INSET - BUTTON_SIZE).coerceAtLeast(0)
        val status = diagram.sourceStatus
        val steps = listOf<JComponent>(previousButton, nextButton, routeButton, status, sourceRepair)
            .filter { it.isVisible && (it !== sourceRepair || status.isVisible) }
        stepBackground.isVisible = steps.isNotEmpty()
        if (steps.isEmpty()) return
        val columns = ((availableWidth - INSET * 2 + GAP) / (BUTTON_SIZE + GAP)).coerceIn(1, steps.size)
        val rows = (steps.size + columns - 1) / columns
        val top = (bottom - (rows - 1) * (BUTTON_SIZE + GAP)).coerceAtLeast(0)
        stepBackground.setBounds(INSET, top, columns * (BUTTON_SIZE + GAP) - GAP, bottom + BUTTON_SIZE - top)
        steps.forEachIndexed { index, button ->
            button.setBounds(INSET + (index % columns) * (BUTTON_SIZE + GAP),
                (bottom - (rows - 1 - index / columns) * (BUTTON_SIZE + GAP)).coerceAtLeast(0),
                BUTTON_SIZE, BUTTON_SIZE)
        }
    }

    internal fun clusterItems() = diagram.clusters.mapIndexed { index, cluster ->
        DiagramHierarchyItem(cluster.title.replace('\n', ' '), 0, index, diagram.currentNodeId in cluster.nodeIds)
    }

    private fun showClusterMenu() = clusterPopup.toggle()

    private fun showBehaviorMenu() {
        behaviorPopup.toggle()
    }

    fun refreshBehavior() = behaviorPopup.refresh()

    fun dispose() {
        retryCounts = null
        routeAction = null
        pendingQuestions.update(0, null)
        clusterPopup.dispose()
        hierarchyPopup.dispose()
        behaviorPopup.dispose()
    }

    private fun button(icon: Icon, label: String, action: () -> Unit): JButton = DiagramIconButton(icon, quiet = true).apply {
        toolTipText = HtmlChunk.text(label).toString()
        getAccessibleContext().accessibleName = label
        preferredSize = Dimension(BUTTON_SIZE, BUTTON_SIZE)
        addActionListener { action() }
    }

    companion object {
        private const val BUTTON_SIZE = 32
        private const val GAP = 1
        private const val INSET = 12
    }
}
