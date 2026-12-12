package com.lessplain.diagram

import com.lessplain.diagram.geometry.PlacedCluster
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
    val folded = mutableSetOf<String>()
    private val expanded = mutableSetOf<String>()
    var semanticZoom = false
    var observations: Map<String, Int> = emptyMap()
    var changes = emptySet<String>()
    var traceEdges: Set<String>? = null
    var replayStep: ((Int) -> Unit)? = null
    var onHit: ((String) -> Unit)? = null
    var closeDock: (() -> Unit)? = null
    @Volatile var perspective: List<DiagramCluster>? = null
        private set
    private val overview get() = semanticZoom && diagram.zoom < 0.55
    private fun collapsed(c: PlacedCluster) = c.id in folded || (overview && c.id !in expanded)

    fun regroup(mode: String) {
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
        folded.clear()
        expanded.clear()
        diagram.repaint()
    }

    fun fold(id: String) {
        expanded.remove(id)
        folded.add(id)
        diagram.repaint()
    }

    fun unfold(id: String) {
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

    private fun hit(x: Int, y: Int): String? {
        if (traceEdges == null) return null
        val point = diagram.screenToWorld(Point(x, y))
        return diagram.layout.nodes.values.firstOrNull { it.bounds.contains(point) }?.node?.id
    }

    override fun contains(x: Int, y: Int) = group(x, y) != null || hit(x, y) != null

    init {
        cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (e.button != MouseEvent.BUTTON1) return
                val c = group(e.x, e.y)
                if (c == null) hit(e.x, e.y)?.let { onHit?.invoke(it) }
                else {
                    folded.remove(c.id)
                    expanded.add(c.id)
                    if (overview) diagram.zoom = 0.92
                    val id = diagram.currentNodeId?.takeIf { it in c.nodeIds } ?: c.nodeIds.firstOrNull()
                    id?.let { diagram.centerOnNode(it) }
                    diagram.repaint()
                }
            }
        })
    }

    override fun paintComponent(graphics: Graphics) {
        if (!overview && folded.isEmpty() && observations.isEmpty() && changes.isEmpty()) return
        val g = graphics.create() as Graphics2D
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.font = diagram.font.deriveFont(Font.BOLD, 13f)
            val z = diagram.zoom
            fun x(v: Double) = (width / 2.0 + (v - diagram.centerX) * z).toInt()
            fun y(v: Double) = (height / 2.0 + (v - diagram.centerY) * z).toInt()
            for (id in changes + observations.keys) {
                val b = diagram.layout.nodes[id]?.bounds ?: continue
                val text = observations[id]?.let { "×$it" } ?: "Δ"
                val w = g.fontMetrics.stringWidth(text) + 12
                val left = x(b.maxX) - w / 2
                val top = y(b.minY) - 9
                g.color = if (id in changes) Theme.warning else Theme.success
                g.fillRoundRect(left, top, w, 20, 12, 12)
                g.color = Theme.canvas
                g.drawString(text, left + 6, top + 15)
            }
            for (c in diagram.clusters.filter(::collapsed)) {
                val b = c.bounds
                val r = Rectangle(x(b.x), y(b.y), (b.width * z).toInt(), (b.height * z).toInt())
                val clip = g.clip
                g.clip(r)
                g.color = Theme.group
                g.fill(r)
                g.color = if (diagram.currentNodeId in c.nodeIds) Theme.graphSelection else Theme.border
                g.drawRoundRect(r.x, r.y, r.width - 1, r.height - 1, 12, 12)
                val full = c.title.substringAfterLast("  ›  ")
                val suffix = "  ·  ${c.nodeIds.size}"
                var name = full
                while (name.isNotEmpty() && g.fontMetrics.stringWidth("+  $name…$suffix") > r.width - 8) {
                    name = name.dropLast(1)
                }
                val label = if (name.isEmpty()) "+ ${c.nodeIds.size}" else "+  $name" + (if (name == full) "" else "…") + suffix
                g.color = Theme.foreground
                g.drawString(label, r.x + ((r.width - g.fontMetrics.stringWidth(label)) / 2).coerceAtLeast(3), r.y + r.height / 2 + 5)
                g.clip = clip
            }
        } finally {
            g.dispose()
        }
    }
}
