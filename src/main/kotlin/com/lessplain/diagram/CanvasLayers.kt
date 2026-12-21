package com.lessplain.diagram

import com.lessplain.diagram.geometry.PlacedCluster
import com.lessplain.diagram.render.paintFramePorts
import com.lessplain.diagram.render.paintFoldArrow
import com.lessplain.diagram.interaction.clusterFoldAt
import com.lessplain.diagram.interaction.centerOnNode
import com.lessplain.diagram.interaction.moveCameraTo
import com.lessplain.diagram.geometry.UnderstandingGraphLayout
import com.lessplain.diagram.interaction.screenToWorld
import com.lessplain.diagram.interaction.selectUnderstandingNode
import com.lessplain.model.DiagramCluster
import com.lessplain.model.sourceAnchor
import com.lessplain.ui.components.UnderstandingUiStyle as Theme
import java.awt.*
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.JComponent

/** 折叠状态在界面线程维护，后台布局只读取不可变的分组 ID 快照。 */
internal class CanvasLayers(private val diagram: UnderstandingDiagram) : JComponent() {
    @Volatile var compactIds: Set<String> = emptySet()
        private set
    private var anchor: String? = null
    val folded = mutableSetOf<String>()
    private val expanded = mutableSetOf<String>()
    var semanticZoom = false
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
    var mode = "原图"
        private set
    var openEvidence: ((String) -> Unit)? = null
    var closeDock: (() -> Unit)? = null
    @Volatile var perspective: List<DiagramCluster>? = null
        private set
    private val overview get() = semanticZoom && diagram.zoom < 0.55
    private fun collapsed(c: PlacedCluster) = c.id in folded || (overview && c.id !in expanded && diagram.details.node !in c.nodeIds)

    fun regroup(mode: String) {
        if (this.mode == mode) return
        this.mode = mode
        val graph = diagram.record.graph
        perspective = if (mode == "原图") null else graph.nodes.groupBy { node ->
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

    fun reset() {
        clearFolds()
        updateLayout()
    }

    fun updateLayout(keepHeader: String? = null) {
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
        val old = before.clusters.firstOrNull { it.id == id }?.bounds ?: return false
        val new = diagram.clusters.firstOrNull { it.id == id }?.bounds ?: return false
        diagram.moveCameraTo(diagram.centerX + new.x - old.x, diagram.centerY + new.y - old.y)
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
        return (diagram.transition.frame ?: diagram.layout).clusters.firstOrNull { collapsed(it) && it.bounds.contains(p) }
    }

    override fun contains(x: Int, y: Int) = group(x, y) != null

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
            val hidden = layout.clusters.filter { it.compact || collapsed(it) }
            val active = layout.connections[activeLink]
            for (c in hidden) {
                val b = c.bounds
                val r = Rectangle(x(b.x), y(b.y), (b.width * z).toInt(), (b.height * z).toInt())
                if (!g.hitClip(r.x, r.y, r.width, r.height)) continue
                val clip = g.clip
                g.clip(r)
                g.color = Theme.node
                val arc = Theme.NODE_ARC
                g.fillRoundRect(r.x, r.y, r.width - 1, r.height - 1, arc, arc)
                g.color = when {
                    active?.from == c || active?.to == c -> Theme.accent
                    diagram.currentNodeId in c.nodeIds -> Theme.graphSelection
                    else -> Theme.nodeBorder
                }
                g.drawRoundRect(r.x, r.y, r.width - 1, r.height - 1, arc, arc)
                val arrow = g.create() as Graphics2D
                try {
                    arrow.translate(width / 2.0 - diagram.centerX * z, height / 2.0 - diagram.centerY * z)
                    arrow.scale(z, z)
                    paintFoldArrow(arrow, c, collapsed = true)
                } finally { arrow.dispose() }
                val full = c.title.substringAfterLast("  ›  ")
                val edits = c.nodeIds.count { it in changes }
                val suffix = "  ·  ${c.nodeIds.size}" + if (edits > 0) "  Δ$edits" else ""
                var name = full
                val inset = (46 * z).toInt()
                val available = r.width - inset - 8
                while (name.isNotEmpty() && g.fontMetrics.stringWidth("$name…$suffix") > available) {
                    name = name.dropLast(1)
                }
                val label = if (name.isEmpty()) "${c.nodeIds.size}" else name + (if (name == full) "" else "…") + suffix
                g.color = Theme.foreground
                val left = ((r.width - g.fontMetrics.stringWidth(label)) / 2).coerceAtLeast(inset)
                g.drawString(label, r.x + left, r.y + (r.height + g.fontMetrics.ascent - g.fontMetrics.descent) / 2)
                g.clip = clip
            }
            if (hidden.isNotEmpty()) paintFramePorts(g, layout.connections.values,
                hidden.mapTo(hashSetOf()) { it.id }, diagram.highlightedEdgeIds, activeLink, ::x, ::y, z)
        } finally {
            g.dispose()
        }
    }
}
