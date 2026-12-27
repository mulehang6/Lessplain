package com.lessplain.diagram

import com.intellij.openapi.util.text.HtmlChunk
import com.lessplain.diagram.geometry.DiagramClusterText
import com.lessplain.diagram.geometry.PlacedCluster
import com.lessplain.diagram.geometry.UnderstandingGraphLayout
import com.lessplain.diagram.interaction.clusterFoldAt
import com.lessplain.diagram.interaction.screenToWorld
import com.lessplain.diagram.interaction.selectUnderstandingNode
import com.lessplain.diagram.render.paintFoldedCluster
import com.lessplain.diagram.render.paintFramePorts
import com.lessplain.diagram.viewport.centerOnNode
import com.lessplain.diagram.viewport.moveCameraTo
import com.lessplain.model.graph.DiagramCluster
import com.lessplain.model.graph.sourceAnchor
import com.lessplain.ui.components.UnderstandingUiStyle as Theme
import java.awt.*
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.JComponent

/** 折叠状态在界面线程维护，后台布局只读取不可变的分组 ID 快照。 */
internal class CanvasLayers(private val diagram: UnderstandingDiagram) : JComponent() {
    companion object {
        const val DEFAULT_MODE = "讲解脉络"
        val modes = listOf(DEFAULT_MODE, "目录", "文件", "流程角色")
    }

    @Volatile var compactIds: Set<String> = emptySet()
        private set
    private var anchor: String? = null
    val folded = mutableSetOf<String>()
    private val expanded = mutableSetOf<String>()
    private var overview = false
    var semanticZoom = false
        set(value) {
            if (field == value) return
            field = value
            updateLayout()
        }
    var changes = emptySet<String>()
    var highlightedLink: String? = null
        set(value) {
            if (field == value) return
            field = value
            diagram.repaint()
        }
    var hoveredLink: String? = null
        set(value) {
            if (field == value) return
            field = value
            diagram.repaint()
        }
    val activeLink get() = (hoveredLink ?: highlightedLink)?.takeIf { it in diagram.layout.connections }
    var layoutChanged: (() -> Unit)? = null
    var mode = DEFAULT_MODE
        private set
    var showConnections: ((Boolean) -> Unit)? = null
    var connectionsOpen = false
    var openEvidence: ((String) -> Unit)? = null
    var closeDock: (() -> Unit)? = null
    @Volatile var perspective: List<DiagramCluster>? = null
        private set
    private fun collapsed(c: PlacedCluster) = c.id in folded || (overview && c.id !in expanded && diagram.details.node !in c.nodeIds)

    fun regroup(mode: String) {
        if (this.mode == mode) return
        if (connectionsOpen) showConnections?.invoke(false)
        this.mode = mode
        val graph = diagram.record.graph
        perspective = if (mode == DEFAULT_MODE) null else graph.nodes.groupBy { node ->
            val path = graph.sourceAnchor(node)?.path
            when (mode) {
                "目录" -> path?.substringBeforeLast('/', "根目录") ?: "未定位"
                "文件" -> path ?: "未定位"
                else -> when {
                    node.id in diagram.branchIds -> "分支决策"
                    node.id in diagram.startIds -> "入口"
                    node.id in diagram.endIds -> "出口"
                    else -> "处理步骤"
                }
            }
        }.entries.mapIndexed { i, (name, nodes) ->
            DiagramCluster("@view$i", name, nodes.mapTo(linkedSetOf()) { it.id })
        }
        clearFolds()
        compactIds = emptySet()
        diagram.reframe()
    }

    private fun clearFolds() {
        hoveredLink = null
        highlightedLink = null
        anchor = null
        folded.clear()
        expanded.clear()
        diagram.repaint()
    }

    /** 首次排版前恢复语义分组和手动折叠，过滤已消失的分组。 */
    fun restore(state: com.lessplain.ide.canvas.GraphViewState) {
        state.perspective?.takeIf { it in modes }?.let(::regroup)
        val groups = perspective ?: diagram.clusterSpecs
        folded += groups.map { it.id }.filter { it in state.folded }
        semanticZoom = state.semanticZoom
        diagram.controls.refreshTools()
        compactIds = folded.toSet()
        if (compactIds.isNotEmpty()) diagram.requestLayout()
    }

    fun reset() {
        clearFolds()
        updateLayout()
    }

    fun updateLayout(keepHeader: String? = null) {
        // 两个阈值之间保持当前形态，避免在临界缩放下连续触发整图重排。
        overview = semanticZoom && diagram.zoom < (if (overview) 0.80 else 0.70)
        if (!overview) expanded.clear()
        val next = diagram.clusters.filter(::collapsed).mapTo(linkedSetOf()) { it.id }
        if (next == compactIds) return
        compactIds = next
        anchor = keepHeader
        diagram.reframe()
    }

    /** 单击箭头后让同一标题留在原来的屏幕位置，避免跳回远处的选中节点。 */
    fun restoreHeader(before: UnderstandingGraphLayout): Boolean {
        val id = anchor ?: return false
        anchor = null
        val old = before.clusters.firstOrNull { it.id == id }?.let(DiagramClusterText::foldBounds) ?: return false
        val new = diagram.clusters.firstOrNull { it.id == id }?.let(DiagramClusterText::foldBounds) ?: return false
        diagram.moveCameraTo(diagram.centerX + new.centerX - old.centerX, diagram.centerY + new.centerY - old.centerY)
        return true
    }

    fun foldAll() {
        diagram.details.dismiss()
        expanded.clear()
        folded.addAll(diagram.clusters.map { it.id })
        updateLayout()
    }

    fun expandAll() {
        semanticZoom = false
        reset()
    }

    fun fold(id: String) {
        if (diagram.clusters.any { it.id == id && diagram.details.node in it.nodeIds }) diagram.details.dismiss()
        expanded.remove(id)
        folded.add(id)
        updateLayout(id)
    }

    fun unfold(id: String, keepHeader: Boolean = false) {
        if (!folded.remove(id) && !overview) return
        if (overview) expanded.add(id)
        updateLayout(id.takeIf { keepHeader })
    }

    fun reveal(id: String) {
        val c = diagram.clusters.firstOrNull { id in it.nodeIds } ?: return
        unfold(c.id)
    }

    fun jump(id: String) {
        reveal(id)
        if (diagram.zoom < 0.65) diagram.zoom = 1.0
        diagram.selectUnderstandingNode(id, notify = true)
        diagram.centerOnNode(id)
    }

    private fun group(x: Int, y: Int): PlacedCluster? {
        val p = diagram.screenToWorld(Point(x, y))
        return (diagram.transition.frame ?: diagram.layout).clusters.firstOrNull {
            collapsed(it) && (if (it.compact) it.bounds else DiagramClusterText.foldBounds(it)).contains(p)
        }
    }

    override fun contains(x: Int, y: Int) = group(x, y) != null

    override fun getToolTipText(event: MouseEvent): String? = group(event.x, event.y)?.let {
        HtmlChunk.text("${it.title} · ${it.nodeIds.size} 个节点 · 点击展开").toString()
    }

    init {
        toolTipText = "展开分组"
        cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (e.button != MouseEvent.BUTTON1) return
                val c = group(e.x, e.y) ?: return
                val arrow = diagram.clusterFoldAt(e.point) == c.id
                unfold(c.id, keepHeader = true)
                if (arrow) return
                if (overview) diagram.zoom = 0.92
                diagram.repaint()
            }
        })
    }

    override fun paintComponent(graphics: Graphics) {
        if (compactIds.isEmpty() && changes.isEmpty() && diagram.transition.frame == null && diagram.clusters.none { it.compact }) return
        val g = graphics.create() as Graphics2D
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.font = diagram.font.deriveFont(Font.BOLD, 13f)
            val z = diagram.zoom * diagram.transition.zoomFactor
            val layout = diagram.transition.frame ?: diagram.layout
            fun x(v: Double) = (width / 2.0 + (v - diagram.centerX) * z).toInt()
            fun y(v: Double) = (height / 2.0 + (v - diagram.centerY) * z).toInt()
            for (id in changes) {
                val b = layout.nodes[id]?.bounds ?: continue
                if (b.isEmpty) continue
                val text = "Δ"
                val w = g.fontMetrics.stringWidth(text) + 12
                val left = x(b.maxX) - w / 2
                val top = y(b.minY) - 9
                g.color = Theme.warning
                g.fillRoundRect(left, top, w, 20, 12, 12)
                g.color = Theme.canvas
                g.drawString(text, left + 6, top + 15)
            }
            val hidden = layout.clusters.filter { it.compact }
            val active = layout.connections[activeLink]
            for (c in hidden) {
                val b = c.bounds
                val r = Rectangle(x(b.x), y(b.y), (b.width * z).toInt(), (b.height * z).toInt())
                paintFoldedCluster(g, c, r, z, diagram.currentNodeId in c.nodeIds,
                    active?.from == c || active?.to == c, if (changes.isEmpty()) 0 else c.nodeIds.count { it in changes })
            }
            if (hidden.isNotEmpty()) paintFramePorts(g, layout.connections.values,
                hidden.mapTo(hashSetOf()) { it.id }, diagram.highlightedEdgeIds, activeLink, ::x, ::y, z)
        } finally {
            g.dispose()
        }
    }
}
