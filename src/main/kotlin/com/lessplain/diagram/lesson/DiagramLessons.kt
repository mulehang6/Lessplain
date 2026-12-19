package com.lessplain.diagram.lesson

import com.lessplain.diagram.UnderstandingDiagram
import com.lessplain.diagram.geometry.DiagramTextMetrics
import com.lessplain.diagram.interaction.moveCameraTo
import com.lessplain.diagram.interaction.screenToWorld
import com.lessplain.ide.uiRead
import com.lessplain.storage.TutorialReferenceKind
import com.lessplain.ui.components.UnderstandingUiStyle as Theme
import java.awt.BasicStroke
import java.awt.Graphics2D
import java.awt.Point
import java.awt.geom.Rectangle2D
import javax.swing.Timer
import kotlin.math.min

/** 布局线程只持有不可变尺寸，不读取 Swing 或教程会话。 */
internal data class LessonSize(val node: String, val height: Double)

internal data class LessonHit(val node: String, val row: OutlineRow? = null)

/** 节点内目录和书本共用世界坐标，子项没有图 ID 和端口。 */
internal class DiagramLessons(private val diagram: UnderstandingDiagram) {
    var restore: Pair<String, ReadingPoint?>? = null
    var linked = emptySet<String>()
    var outline: LinkedOutline? = null
        private set
    @Volatile var size: LessonSize? = null
        private set
    var activate: ((LessonHit) -> Unit)? = null
    private var anchor: String? = null
    private var fromRow = 0.0
    private var start = 0L
    private var selectedIndex = -1
    private val slide = Timer(16) {
        if (fraction() >= 1.0 || !diagram.isShowing) (it.source as Timer).stop()
        diagram.repaint()
    }

    private fun fraction() = ((System.nanoTime() - start) / 150_000_000.0).coerceIn(0.0, 1.0)
    private fun position() = selectedIndex + (fromRow - selectedIndex) * Math.pow(1.0 - fraction(), 3.0)
    private fun rowHeight() = maxOf(27, DiagramTextMetrics.metrics(DiagramTextMetrics.font()).height + 8)
    fun display(id: String?, tree: LinkedOutline?) {
        val old = size
        val previous = selectedIndex
        fromRow = if (slide.isRunning) position() else previous.toDouble()
        outline = tree
        selectedIndex = tree?.visible?.indexOfFirst { it.point != null && it.point == tree.selected } ?: -1
        size = if (id == null || tree == null) null else LessonSize(id, (tree.visible.size * rowHeight() + 14).toDouble())
        slide.stop()
        if (old == size && previous != selectedIndex && previous >= 0 && selectedIndex >= 0 &&
            diagram.isShowing && !java.lang.Boolean.getBoolean("lessplain.reduceMotion")) {
            start = System.nanoTime()
            slide.start()
        }
        if (old != size) {
            anchor = id ?: old?.node
            diagram.reframe()
        } else diagram.repaint()
    }

    /** 能放下目录时保留原来标题的位置，只平移刚好足够的距离。 */
    fun keepHeader(before: com.lessplain.diagram.geometry.UnderstandingGraphLayout): Boolean {
        val id = anchor ?: return false
        anchor = null
        if (size == null && diagram.currentNodeId != id) return false
        val old = before.nodes[id]?.bounds ?: return false
        val next = diagram.layout.nodes[id]?.bounds ?: return false
        val half = diagram.height / (2 * diagram.zoom)
        val margin = 48.0 / diagram.zoom
        val minY = next.maxY - half + margin
        val maxY = next.y + half - margin
        val y = if (minY <= maxY) (diagram.centerY + next.y - old.y).coerceIn(minY, maxY)
            else if (selectedIndex >= 0) bodyTop(id, next) + 7 + (selectedIndex + 0.5) * rowHeight() else maxY
        diagram.moveCameraTo(next.centerX, y)
        return true
    }

    private val questionIndex by lazy {
        diagram.record.graph.run { edges.isEmpty() && nodes.all { it.kind == "question" } }
    }

    private fun bodyTop(id: String, bounds: Rectangle2D): Double {
        val node = diagram.layout.nodes.getValue(id)
        return bounds.y + DiagramTextMetrics.nodeSize(
            node.node.label, questionIndex, id in diagram.branchIds, node.font ?: DiagramTextMetrics.font(),
        ).second
    }

    private fun book(b: Rectangle2D) = Rectangle2D.Double(b.maxX - 52, b.y - 14, 27.0, 27.0)

    fun hit(screen: Point): LessonHit? {
        if (activate == null || linked.isEmpty()) return null
        val point = diagram.screenToWorld(screen)
        val open = size
        for (id in linked) {
            val b = (diagram.transition.frame ?: diagram.layout).nodes[id]?.bounds ?: continue
            if (book(b).contains(point)) return LessonHit(id)
            if (open?.node != id || !b.contains(point)) continue
            val offset = point.y - (bodyTop(id, b) + 7)
            if (offset >= 0 && offset < open.height - 14) {
                val row = outline?.visible?.getOrNull((offset / rowHeight()).toInt()) ?: continue
                return LessonHit(id, row)
            }
        }
        return null
    }

    fun click(point: Point): Boolean {
        val target = hit(point) ?: return false
        uiRead { activate?.invoke(target) }
        return true
    }

    fun paint(g: Graphics2D, id: String, bounds: Rectangle2D) {
        if (id !in linked) return
        val icon = book(bounds)
        val x = icon.x.toInt()
        val y = icon.y.toInt()
        val open = size?.takeIf { it.node == id }
        g.color = if (open == null) Theme.surface else Theme.graphSelectionSurface
        g.fillRoundRect(x, y, 27, 27, 8, 8)
        g.stroke = BasicStroke(1.3f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        g.color = if (open == null) Theme.border else Theme.graphSelection
        g.drawRoundRect(x, y, 27, 27, 8, 8)
        g.color = Theme.graphSelection
        for (side in listOf(-1, 1)) {
            g.drawPolyline(intArrayOf(x + 13, x + 13 + side * 4, x + 13 + side * 8, x + 13 + side * 8, x + 13 + side * 4, x + 13),
                intArrayOf(y + 9, y + 7, y + 7, y + 18, y + 18, y + 20), 6)
        }
        g.drawLine(x + 13, y + 9, x + 13, y + 20)
        val tree = outline ?: return
        if (open == null) return
        val top = bodyTop(id, bounds)
        if (top >= bounds.maxY - 1) return
        val left = bounds.x.toInt() + 7
        val w = bounds.width.toInt() - 14
        val h = rowHeight()
        val rows = g.create() as Graphics2D
        try {
            rows.clip(bounds)
            rows.color = Theme.border
            rows.drawLine(left, top.toInt(), left + w, top.toInt())
            if (selectedIndex >= 0) {
                val progress = tree.route.indexOf(tree.selected) + 1
                if (progress > 0) {
                    rows.color = Theme.graphSelection
                    rows.fillRoundRect(left, top.toInt() - 1, w * progress / tree.route.size, 2, 2, 2)
                }
                val sy = (top + 7 + (if (slide.isRunning) position() else selectedIndex.toDouble()) * h).toInt()
                rows.color = Theme.alpha(Theme.graphSelection, 35)
                rows.fillRoundRect(left, sy, w, h, 7, 7)
                rows.color = Theme.graphSelection
                rows.fillRoundRect(left, sy + 5, 3, h - 10, 3, 3)
            }
            tree.visible.forEachIndexed { index, row ->
                val cy = top.toInt() + 7 + h * index + h / 2
                val indent = min(row.depth, 5) * 14
                val cx = left + 10 + indent
                val baseline = cy + (rows.fontMetrics.ascent - rows.fontMetrics.descent) / 2
                rows.color = Theme.alpha(Theme.muted, 78)
                for (depth in 0 until min(row.depth, 5)) {
                    val rail = left + 10 + depth * 14
                    rows.drawLine(rail, cy - h / 2, rail, cy + h / 2)
                }
                rows.color = if (index == selectedIndex || row.pageDelta != 0) Theme.graphSelection else Theme.muted
                val textX = when {
                    row.pageDelta != 0 -> cx
                    row.point != null -> {
                        val number = if (row.point.step.startsWith("answer:")) "↳" else row.number.toString()
                        rows.drawString(number, cx - rows.fontMetrics.stringWidth(number) / 2, baseline)
                        cx + 16
                    }
                    else -> {
                        if (row.key in tree.closed) rows.drawPolyline(intArrayOf(cx - 2, cx + 2, cx - 2), intArrayOf(cy - 4, cy, cy + 4), 3)
                        else rows.drawPolyline(intArrayOf(cx - 4, cx, cx + 4), intArrayOf(cy - 2, cy + 2, cy - 2), 3)
                        if (row.kind == TutorialReferenceKind.FOLDER) {
                            rows.drawRoundRect(cx + 11, cy - 4, 13, 10, 2, 2)
                            rows.drawLine(cx + 12, cy - 6, cx + 17, cy - 6)
                        } else {
                            rows.drawRoundRect(cx + 13, cy - 6, 10, 13, 2, 2)
                            rows.drawLine(cx + 16, cy, cx + 20, cy)
                            rows.drawLine(cx + 16, cy + 3, cx + 19, cy + 3)
                        }
                        cx + 32
                    }
                }
                if (row.pageDelta == 0) rows.color = Theme.foreground
                val room = left + w - textX - 6
                var label = row.title.take(100)
                if (label.length < row.title.length || rows.fontMetrics.stringWidth(label) > room) {
                    while (label.isNotEmpty() && rows.fontMetrics.stringWidth("$label…") > room) label = label.dropLast(1)
                    label += "…"
                }
                rows.drawString(label, textX, baseline)
            }
        } finally {
            rows.dispose()
        }
    }

    fun dispose() {
        slide.stop()
        activate = null
    }
}
