package com.lessplain.diagram

import com.lessplain.diagram.geometry.PlacedCluster
import com.lessplain.diagram.render.paintFramePorts
import com.lessplain.diagram.interaction.centerOnNode
import com.lessplain.diagram.interaction.screenToWorld
import com.lessplain.diagram.interaction.selectUnderstandingNode
import com.lessplain.model.DiagramCluster
import com.lessplain.model.sourceAnchor
import com.lessplain.ui.components.UnderstandingUiStyle as Theme
import java.awt.*
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.JComponent

/** 折叠层截获命中，底层坐标和跨组连线保留。背景重排只在显式切换视角时触发。 */
internal class CanvasLayers(private val diagram: UnderstandingDiagram) : JComponent() {
    internal val motion = FoldMotion(diagram)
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
    var closeDock: (() -> Unit)? = null
    @Volatile var perspective: List<DiagramCluster>? = null
        private set
    private val overview get() = semanticZoom && diagram.zoom < 0.55
    private fun collapsed(c: PlacedCluster) = c.id in folded || (overview && c.id !in expanded)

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
        reset()
        diagram.reframe()
    }

    fun reset() {
        hoveredLink = null
        highlightedLink = null
        motion.stop()
        folded.clear()
        expanded.clear()
        diagram.repaint()
    }

    fun expandAll() {
        val hidden = diagram.clusters.filter(::collapsed)
        semanticZoom = false
        reset()
        if (hidden.size <= 6) hidden.forEach { motion.change(it, false) }
    }

    fun fold(id: String) {
        diagram.clusters.firstOrNull { it.id == id && !collapsed(it) }?.let { motion.change(it, true) }
        expanded.remove(id)
        folded.add(id)
        diagram.repaint()
    }

    fun unfold(id: String) {
        diagram.clusters.firstOrNull { it.id == id && collapsed(it) }?.let { motion.change(it, false) }
        folded.remove(id)
        if (overview) expanded.add(id)
        diagram.repaint()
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
        return diagram.clusters.firstOrNull { collapsed(it) && it.bounds.contains(p) }
    }

    override fun contains(x: Int, y: Int) = group(x, y) != null

    init {
        cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (e.button != MouseEvent.BUTTON1) return
                val c = group(e.x, e.y) ?: return
                unfold(c.id)
                if (overview) diagram.zoom = 0.92
                val id = diagram.currentNodeId?.takeIf { it in c.nodeIds } ?: c.nodeIds.firstOrNull()
                id?.let { diagram.centerOnNode(it) }
                diagram.repaint()
            }
        })
    }

    override fun paintComponent(graphics: Graphics) {
        if (!overview && folded.isEmpty() && changes.isEmpty() && !motion.active) return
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
                val text = "Δ"
                val w = g.fontMetrics.stringWidth(text) + 12
                val left = x(b.maxX) - w / 2
                val top = y(b.minY) - 9
                g.color = Theme.warning
                g.fillRoundRect(left, top, w, 20, 12, 12)
                g.color = Theme.canvas
                g.drawString(text, left + 6, top + 15)
            }
            val hidden = layout.clusters.filter { collapsed(it) || motion.moving(it.id) }
            val active = diagram.layout.connections[activeLink]
            for (c in hidden) {
                val b = c.bounds
                val r = Rectangle(x(b.x), y(b.y), (b.width * z).toInt(), (b.height * z).toInt())
                if (!g.hitClip(r.x, r.y, r.width, r.height)) continue
                val clip = g.clip
                g.clip(r)
                g.color = Theme.group
                g.fill(r)
                g.color = when {
                    active?.from == c || active?.to == c -> Theme.accent
                    diagram.currentNodeId in c.nodeIds -> Theme.graphSelection
                    else -> Theme.border
                }
                g.drawRoundRect(r.x, r.y, r.width - 1, r.height - 1, 12, 12)
                val previous = g.composite
                g.composite = AlphaComposite.SrcOver.derive(motion.paint(g, r, c.id))
                val full = c.title.substringAfterLast("  ›  ")
                val edits = c.nodeIds.count { it in changes }
                val suffix = "  ·  ${c.nodeIds.size}" + if (edits > 0) "  Δ$edits" else ""
                var name = full
                while (name.isNotEmpty() && g.fontMetrics.stringWidth("+  $name…$suffix") > r.width - 8) {
                    name = name.dropLast(1)
                }
                val label = if (name.isEmpty()) "+ ${c.nodeIds.size}" else "+  $name" + (if (name == full) "" else "…") + suffix
                g.color = Theme.foreground
                g.drawString(label, r.x + ((r.width - g.fontMetrics.stringWidth(label)) / 2).coerceAtLeast(3), r.y + r.height / 2 + 5)
                g.composite = previous
                g.clip = clip
            }
            if (hidden.isNotEmpty()) paintFramePorts(g, diagram.layout.connections.values,
                hidden.mapTo(hashSetOf()) { it.id }, diagram.highlightedEdgeIds, activeLink, ::x, ::y, z)
        } finally {
            g.dispose()
        }
    }
}
