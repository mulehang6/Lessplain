package com.lessplain.diagram.detail

import com.intellij.openapi.util.text.HtmlChunk
import com.intellij.util.ui.JBUI
import com.lessplain.core.graph.SourceNode
import com.lessplain.diagram.UnderstandingDiagram
import com.lessplain.diagram.interaction.moveCameraTo
import com.lessplain.diagram.interaction.screenToWorld
import com.lessplain.diagram.interaction.selectUnderstandingNode
import com.lessplain.model.NodeDetail
import com.lessplain.model.nodeDetails
import java.awt.Point
import java.awt.event.ActionEvent
import java.awt.geom.Point2D
import javax.swing.AbstractAction
import javax.swing.KeyStroke
import javax.swing.Timer

/** 细讲只是原节点的一种展开状态。数据、焦点和坐标系都由原画布持有。 */
internal class DetailFan(private val diagram: UnderstandingDiagram) : AutoCloseable {
    private val labels = diagram.record.graph.nodes.associate { it.id to it.label }
    private val rows by lazy { diagram.record.graph.nodeDetails() }
    private var activate: ((String, NodeDetail) -> Unit)? = null
    var nodes = emptySet<String>()
        private set
    @Volatile var size: DetailSize? = null
        private set
    val node get() = size?.node
    var originalCenter: Point2D.Double? = null
        private set
    var originalZoom: Double? = null
        private set
    private var owner: String? = null
    private val savedKeys = mutableMapOf<KeyStroke, Any?>()
    private var originalName: String? = null
    var index = 0
        private set
    private var positioned = false
    private var hover: FanHit? = null
    private var progress = 1f
    private var started = 0L
    private var shift = 0
    private val animation = Timer(16) { tick() }
    private var release: ((NodeDetail, Boolean) -> Unit)? = null
    private var current: NodeDetail? = null
    private var positions = IntArray(0)
    var fileIndex = 0
        private set
    private val page get() = rows.getValue(requireNotNull(node))[fileIndex]

    private fun installKeys() {
        val inputs = diagram.inputMap
        for (key in listOf("UP", "DOWN", "LEFT", "RIGHT", "ESCAPE", "ENTER", "HOME", "END")) {
            val stroke = KeyStroke.getKeyStroke(key)
            savedKeys[stroke] = inputs.get(stroke)
            inputs.put(stroke, "detail-$key")
            diagram.actionMap.put("detail-$key", object : AbstractAction() {
                override fun actionPerformed(e: ActionEvent) = perform(key)
            })
        }
        originalName = diagram.accessibleContext.accessibleName
    }

    fun bind(
        source: (String) -> SourceNode?,
        onDismiss: (NodeDetail, Boolean) -> Unit = { _, _ -> },
        select: (SourceNode, NodeDetail) -> Unit,
    ): AutoCloseable {
        release = onDismiss
        nodes = rows.keys.filterTo(linkedSetOf()) { source(it) != null }
        activate = { id, detail -> source(id)?.let { select(it, detail) } }
        return AutoCloseable { close() }
    }

    private var waitingForNode: String? = null

    /** 源码入口始终进入阅读，保持编辑器焦点，也不把再次进入解释为收起。 */
    fun openFromSource(id: String): Boolean {
        if (id !in nodes) return false
        val target = diagram.layout.nodes[id] ?: return false
        diagram.layers.reveal(id)
        if (target.bounds.isEmpty) {
            waitingForNode = id
            return true
        }
        if (node == id) choose(index) else open(id, focus = false)
        return true
    }

    fun open(id: String, focus: Boolean = true) {
        waitingForNode = null
        if (id !in nodes) return
        if (node == id) return dismiss()
        val root = diagram.layout.nodes[id]?.bounds ?: return
        if (root.isEmpty) return
        if (node != null) dismiss()
        if (originalCenter == null) {
            originalCenter = diagram.center
            originalZoom = diagram.zoom
        }
        owner = id
        val pages = rows.getValue(id)
        positions = IntArray(pages.size)
        size = DetailSize(
            id, pages.maxOf { it.steps.size }.coerceAtMost(4), JBUI.scale(100) / 100f,
            root.width, root.height,
        )
        fileIndex = 0
        index = 0
        hover = null
        diagram.selectUnderstandingNode(id)
        installKeys()
        if (focus) diagram.requestFocusInWindow()
        choose(0)
        diagram.reframe()
    }

    private fun changeFile(next: Int) {
        if (next !in positions.indices) return
        fileIndex = next
        index = positions[next]
        hover = null
        choose(index)
    }

    /** 编辑器里旧气泡的延迟事件不能推进新的阅读位置。 */
    fun moveStep(origin: NodeDetail, delta: Int) {
        if (current === origin) choose(index + delta)
    }

    val topicCount get() = positions.size

    fun moveTopic(origin: NodeDetail, delta: Int) {
        if (current === origin) changeFile(fileIndex + delta)
    }

    fun closeReading(origin: NodeDetail) {
        if (current === origin) dismiss(returnToNode = true)
    }

    private fun perform(key: String) {
        if (node == null) return
        when (key) {
            "UP" -> choose(index - 1)
            "DOWN" -> choose(index + 1)
            "LEFT" -> changeFile(fileIndex - 1)
            "RIGHT" -> changeFile(fileIndex + 1)
            "HOME" -> choose(0)
            "END" -> choose(page.steps.lastIndex)
            "ENTER" -> choose(index)
            "ESCAPE" -> dismiss()
        }
    }

    private fun choose(next: Int) {
        val id = node ?: return
        val detail = page.steps.getOrNull(next)?.copy() ?: return
        current = detail
        positions[fileIndex] = next
        shift = (next - index).coerceIn(-1, 1)
        index = next
        diagram.accessibleContext.accessibleName = "${labels.getValue(id)} · ${page.title} · ${index + 1} / ${detail.count} · ${detail.title}"
        activate?.invoke(id, detail)
        started = System.nanoTime()
        animation.stop()
        if (diagram.isShowing && !java.lang.Boolean.getBoolean("lessplain.reduceMotion")) {
            progress = 0f
            animation.start()
        } else progress = 1f
        diagram.repaint()
    }

    private fun tick() {
        val remaining = (1f - (System.nanoTime() - started) / 180_000_000f).coerceIn(0f, 1f)
        progress = 1f - remaining * remaining * remaining
        if (remaining == 0f) animation.stop()
        diagram.repaint()
    }

    /** 重排完成后给标题、相邻节点和工具条留出空间，收起时恢复打开前的视口。 */
    fun place(): Boolean {
        waitingForNode?.let { id ->
            waitingForNode = null
            if (id == diagram.currentNodeId && diagram.layout.nodes[id]?.bounds?.isEmpty == false) {
                open(id, focus = false)
                return true
            }
        }
        val id = owner ?: return false
        if (size == null) {
            diagram.zoom = requireNotNull(originalZoom)
            val previous = requireNotNull(originalCenter)
            originalCenter = null
            originalZoom = null
            owner = null
            if (diagram.currentNodeId != id) return false
            diagram.moveCameraTo(previous.x, previous.y)
            return true
        }
        val root = diagram.layout.nodes[id]?.bounds ?: return false
        positioned = true
        val b = requireNotNull(size).area(root)
        val top = maxOf(diagram.controls.height, diagram.header.height)
        val fit = minOf((diagram.width - 48.0) / (b.width + 68), (diagram.height - top - 36.0) / (b.height + 104))
        diagram.zoom = fit.coerceIn(0.35, 1.15)
        diagram.moveCameraTo(b.centerX, b.centerY - (top + 12) / (2 * diagram.zoom))
        return true
    }

    fun content(): FanContent? {
        if (!positioned) return null
        val expanded = size ?: return null
        val b = (diagram.transition.frame ?: diagram.layout).nodes[expanded.node]?.bounds ?: return null
        val frame = expanded.layout(b, page.steps.size, index, fileIndex > 0, fileIndex < positions.lastIndex)
        return FanContent(expanded.node, frame, page.title, page.steps, index, hover, progress, shift,
            diagram.transition.layoutProgress, "${fileIndex + 1}/${positions.size}")
    }

    private fun local(point: Point): Point? {
        val expanded = size ?: return null
        val root = (diagram.transition.frame ?: diagram.layout).nodes[expanded.node]?.bounds ?: return null
        if (!positioned) return null
        val b = expanded.area(root)
        val world = diagram.screenToWorld(point)
        val reveal = diagram.transition.layoutProgress
        if (world.x < root.x && reveal < 1.0) {
            if (reveal <= 0.0) return null
            world.x = root.x + (world.x - root.x) / reveal
            world.y = root.centerY + (world.y - root.centerY) / reveal
        }
        return if (b.contains(world)) Point((world.x - b.x).toInt(), (world.y - b.y).toInt()) else null
    }

    private fun hit(point: Point): FanHit? = local(point)?.let { content()?.layout?.hit(it) }

    fun hover(point: Point?): Boolean {
        val next = point?.let(::hit)
        if (hover != next) {
            hover = next
            diagram.repaint()
        }
        return next != null
    }

    fun click(point: Point): Boolean {
        when (val target = hit(point)) {
            is FanHit.Row -> choose(target.index)
            is FanHit.Control -> perform(target.name)
            null -> return false
        }
        return true
    }

    fun scroll(point: Point, direction: Int): Boolean {
        if (local(point) == null) return false
        choose(index + direction)
        return true
    }

    fun tooltip(point: Point): String? {
        val position = local(point) ?: return null
        val layout = content()?.layout ?: return null
        if (layout.heading.contains(position)) return HtmlChunk.text(page.title).toString()
        val text = when (val hit = layout.hit(position)) {
            is FanHit.Row -> page.steps[hit.index].let { it.title + "\n" + it.anchor.path }
            is FanHit.Control -> when (hit.name) {
                "UP" -> "上一条讲解 ↑"
                "DOWN" -> "下一条讲解 ↓"
                "LEFT" -> "上一篇讲解 ←"
                "RIGHT" -> "下一篇讲解 →"
                else -> "收起细讲 Esc"
            }
            else -> null
        } ?: return null
        return "<html>" + text.lines().joinToString("<br>") { HtmlChunk.text(it).toString() } + "</html>"
    }

    fun dismiss(returnToNode: Boolean = false) {
        if (node == null) return
        animation.stop()
        size = null
        positioned = false
        hover = null
        for ((stroke, binding) in savedKeys) {
            diagram.actionMap.remove(diagram.inputMap.get(stroke))
            diagram.inputMap.put(stroke, binding)
        }
        savedKeys.clear()
        diagram.accessibleContext.accessibleName = originalName
        val previous = current
        current = null
        if (previous != null) release?.invoke(previous, returnToNode && !diagram.navigationPinned)
        if (!diagram.disposed) diagram.reframe()
    }

    override fun close() {
        waitingForNode = null
        dismiss()
        nodes = emptySet()
        activate = null
        release = null
    }
}
