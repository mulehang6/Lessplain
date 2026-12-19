package com.lessplain.diagram.detail

import com.intellij.openapi.util.text.HtmlChunk
import com.intellij.util.ui.JBUI
import com.lessplain.core.graph.SourceNode
import com.lessplain.diagram.UnderstandingDiagram
import com.lessplain.diagram.interaction.selectUnderstandingNode
import com.lessplain.model.NodeDetail
import com.lessplain.model.nodeDetails
import com.lessplain.ui.components.NativeMenuItem
import com.lessplain.ui.components.showNativeMenu
import java.awt.Cursor
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.Point
import java.awt.event.ActionEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.event.MouseWheelEvent
import javax.swing.AbstractAction
import javax.swing.JPanel
import javax.swing.KeyStroke
import javax.swing.Timer
import javax.swing.ToolTipManager

/** 画布上的临时聚焦层。保留原图的缩放、分组和节点尺寸，关闭时只撤掉这一层。 */
internal class DetailFan(private val diagram: UnderstandingDiagram) : JPanel(), AutoCloseable {
    private val graph = diagram.record.graph
    private val labels = graph.nodes.associate { it.id to it.label }
    private val rows by lazy { graph.nodeDetails() }
    private var activate: ((String, NodeDetail) -> Unit)? = null
    var nodes = emptySet<String>()
        private set
    var node: String? = null
        private set
    var index = 0
        private set
    private var hover: FanHit? = null
    private var progress = 1f
    private var started = 0L
    private var shift = 0
    private val animation = Timer(16) { tick() }
    private var incoming = emptyList<String>()
    private var outgoing = emptyList<String>()

    init {
        isVisible = false
        isOpaque = false
        isFocusable = true
        val pointer = object : MouseAdapter() {
            override fun mousePressed(e: MouseEvent) {
                if (e.button != MouseEvent.BUTTON1) return
                requestFocusInWindow()
                val hit = layoutForFan()?.hit(e.point)
                when (hit) {
                    is FanHit.Row -> choose(hit.index)
                    is FanHit.Control -> perform(hit.name)
                    else -> dismiss()
                }
                e.consume()
            }

            override fun mouseMoved(e: MouseEvent) {
                val hit = layoutForFan()?.hit(e.point)
                if (hover != hit) {
                    hover = hit
                    cursor = Cursor.getPredefinedCursor(if (hit != null) Cursor.HAND_CURSOR else Cursor.DEFAULT_CURSOR)
                    repaint()
                }
            }

            override fun mouseExited(e: MouseEvent) { hover = null; repaint() }
            override fun mouseWheelMoved(e: MouseWheelEvent) {
                val direction = e.preciseWheelRotation.compareTo(0.0)
                if (direction != 0) choose(index + direction)
                e.consume()
            }
        }
        addMouseListener(pointer)
        addMouseMotionListener(pointer)
        addMouseWheelListener(pointer)
        for (key in listOf("UP", "DOWN", "LEFT", "RIGHT", "ESCAPE", "ENTER", "HOME", "END")) {
            getInputMap(WHEN_FOCUSED).put(KeyStroke.getKeyStroke(key), key)
            actionMap.put(key, object : AbstractAction() {
                override fun actionPerformed(e: ActionEvent) = perform(key)
            })
        }
    }

    fun bind(source: (String) -> SourceNode?, select: (SourceNode, NodeDetail) -> Unit): AutoCloseable {
        nodes = rows.keys.filterTo(linkedSetOf()) { source(it) != null }
        activate = { id, detail -> source(id)?.let { select(it, detail) } }
        return AutoCloseable { close() }
    }

    fun open(id: String) {
        if (id !in nodes) return
        incoming = neighbours(id, false)
        outgoing = neighbours(id, true)
        node = id
        index = 0
        hover = null
        diagram.selectUnderstandingNode(id)
        isVisible = true
        ToolTipManager.sharedInstance().registerComponent(this)
        requestFocusInWindow()
        choose(0)
    }

    private fun neighbours(id: String, forward: Boolean) = graph.edges.mapNotNull {
        if (forward && it.from == id) it.to else if (!forward && it.to == id) it.from else null
    }.filter { it != id && it in nodes }.distinct()

    private fun move(ids: List<String>, key: String) {
        if (ids.isEmpty()) return
        if (ids.size == 1) return open(ids.first())
        val button = layoutForFan()?.controls?.get(key) ?: return
        showNativeMenu(this, ids.map { id -> NativeMenuItem(labels.getValue(id), true) { open(id) } },
            Point(button.x, button.y + button.height))
    }

    private fun perform(key: String) {
        when (key) {
            "UP" -> choose(index - 1)
            "DOWN" -> choose(index + 1)
            "LEFT" -> move(incoming, key)
            "RIGHT" -> move(outgoing, key)
            "HOME" -> choose(0)
            "END" -> choose(rows[node].orEmpty().lastIndex)
            "ENTER" -> choose(index)
            "ESCAPE" -> dismiss()
        }
    }

    private fun choose(next: Int) {
        val id = node ?: return
        val detail = rows.getValue(id).getOrNull(next) ?: return
        shift = (next - index).coerceIn(-1, 1)
        index = next
        getAccessibleContext().accessibleName = "${labels[id]} · ${index + 1} / ${rows.getValue(id).size} · ${detail.description}"
        activate?.invoke(id, detail)
        started = System.nanoTime()
        animation.stop()
        if (isShowing && !java.lang.Boolean.getBoolean("lessplain.reduceMotion")) {
            progress = 0f
            animation.start()
        } else progress = 1f
        repaint()
    }

    private fun tick() {
        val remaining = (1f - (System.nanoTime() - started) / 180_000_000f).coerceIn(0f, 1f)
        progress = 1f - remaining * remaining * remaining
        if (remaining == 0f) animation.stop()
        repaint()
    }

    internal fun layoutForFan(): FanLayout? = node?.let {
        fanLayout(width, height, rows.getValue(it).size, index, JBUI.scale(100) / 100f, incoming.isNotEmpty(), outgoing.isNotEmpty())
    }

    override fun getToolTipText(event: MouseEvent): String? {
        val text = when (val hit = layoutForFan()?.hit(event.point)) {
            is FanHit.Row -> rows[node]?.get(hit.index)?.let { it.description + "\n" + it.anchor.path }
            is FanHit.Control -> when (hit.name) {
                "UP" -> "上一条细节 ↑"
                "DOWN" -> "下一条细节 ↓"
                "LEFT" -> "上游节点 ←"
                "RIGHT" -> "下游节点 →"
                else -> "返回原图 Esc"
            }
            else -> null
        } ?: return null
        return "<html>" + text.lines().joinToString("<br>") { HtmlChunk.text(it).toString() } + "</html>"
    }

    override fun paintComponent(g: Graphics) {
        val id = node ?: return
        val layout = layoutForFan() ?: return
        val copy = g.create() as Graphics2D
        try {
            paintFan(copy, layout, labels.getValue(id), rows.getValue(id), index, hover, progress, shift)
        } finally { copy.dispose() }
    }

    fun dismiss() {
        if (node == null) return
        animation.stop()
        node = null
        isVisible = false
        ToolTipManager.sharedInstance().unregisterComponent(this)
        if (!diagram.disposed) diagram.requestFocusInWindow()
    }

    override fun close() {
        dismiss()
        nodes = emptySet()
        activate = null
    }
}
