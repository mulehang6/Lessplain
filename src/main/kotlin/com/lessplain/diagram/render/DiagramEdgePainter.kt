package com.lessplain.diagram.render

import com.lessplain.diagram.geometry.DiagramTextMetrics
import com.lessplain.diagram.geometry.UnderstandingGraphLayout
import com.lessplain.diagram.geometry.PlacedEdge
import com.lessplain.diagram.geometry.visibleEdgeLabel
import com.lessplain.diagram.geometry.DiagramCrossing
import com.lessplain.diagram.geometry.edgeLabelBounds
import com.lessplain.ui.components.UnderstandingUiStyle
import java.awt.BasicStroke
import java.awt.Graphics2D
import java.awt.geom.Path2D
import java.awt.geom.Rectangle2D
import kotlin.math.abs

/** 绘制有向边，并为所有高亮阅读路径提供一致的流动动画。 */
internal object DiagramEdgePainter {
    private val background get() = UnderstandingUiStyle.canvas
    /** 颜色按帧读取，连线再多也只查询一次当前主题。 */
    private class Palette {
        val edge = UnderstandingUiStyle.edge
        val route = UnderstandingUiStyle.accent
        val choice = UnderstandingUiStyle.warning
        val flow = UnderstandingUiStyle.flow
        val label = UnderstandingUiStyle.muted
    }
    private val dashPattern = floatArrayOf(10f, 10f)
    private const val NORMAL_WIDTH = 1.6f
    private val normalStroke = BasicStroke(NORMAL_WIDTH, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)

    private val arrowEmphasis = BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)

    fun paint(g: Graphics2D, layout: UnderstandingGraphLayout, routeIds: Set<String>, animate: Boolean,
        phase: Float, visible: Rectangle2D? = null, crossings: List<DiagramCrossing> = layout.crossings,
        choiceIds: Set<String> = emptySet(), focusedChoice: String? = null) {
        val colors = Palette()
        val edges = layout.edges
        g.font = DiagramTextMetrics.font()
        val pixelMargin = 1.0 / kotlin.math.hypot(g.transform.scaleX, g.transform.shearY).coerceAtLeast(0.01)
        val clipping = visible?.let {
            Rectangle2D.Double(it.x - pixelMargin, it.y - pixelMargin,
                it.width + pixelMargin * 2, it.height + pixelMargin * 2)
        }
        // 远距离总览时跨组连线至少保留一个屏幕像素的可见宽度。
        val cross = if (pixelMargin > 1.0) layout.connections.keys else emptySet()
        fun thickness(edge: PlacedEdge): Float {
            val id = edge.edge.id
            val width = when (id) { focusedChoice -> 4f; in choiceIds -> 2.8f; in routeIds -> 2.4f; else -> NORMAL_WIDTH }
            if (id !in cross) return width
            val scale = pixelMargin.toFloat()
            return maxOf(width, when (id) {
                focusedChoice -> 2.4f * scale
                in choiceIds, in routeIds -> 2f * scale.coerceAtMost(5f)
                else -> scale.coerceAtMost(4f)
            })
        }
        // 按原顺序分层描边。流动动画只改变虚线相位，不必逐帧排序或重建边索引。
        val flow = if (animate && routeIds.isNotEmpty())
            BasicStroke(3f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND, 10f, dashPattern, phase) else null
        fun paintLayer(layer: Int) {
            for (placed in edges) {
                if (priority(placed.edge.id, routeIds, choiceIds, focusedChoice) != layer) continue
                if (clipping != null && !clipping.intersects(placed.paintBounds)) continue
                val candidate = placed.edge.id in choiceIds
                val focused = placed.edge.id == focusedChoice
                val active = placed.edge.id in routeIds && !candidate
                g.color = when { focused -> colors.route; candidate -> colors.choice; active -> colors.route; else -> colors.edge }
                g.stroke = edgeStroke(placed.edge.inferred == true, thickness(placed))
                g.draw(placed.path)
                g.stroke = if (active || candidate || focused) arrowEmphasis else normalStroke
                g.draw(placed.arrowPath)
                if (active && flow != null) {
                    g.color = colors.flow
                    g.stroke = flow
                    g.draw(placed.path)
                }
            }
        }
        paintLayer(0)
        if (routeIds.isNotEmpty()) paintLayer(1)
        if (choiceIds.isNotEmpty()) paintLayer(2)
        if (focusedChoice != null) paintLayer(3)
        paintBridges(g, colors, layout, crossings, routeIds, clipping, choiceIds, focusedChoice, ::thickness)
        edges.forEach { placed ->
            val active = placed.edge.id in routeIds
            val candidate = placed.edge.id in choiceIds
            val focused = placed.edge.id == focusedChoice
            val label = placed.layoutLabel ?: if (active || candidate) {
                visibleEdgeLabel(placed.edge, true) ?: return@forEach
            } else return@forEach
            val bounds = placed.resolvedLabelBounds ?: edgeLabelBounds(placed, label) ?: return@forEach
            if (clipping == null || clipping.intersects(bounds)) paintEdgeLabel(g, colors, label, bounds, active, candidate, focused)
        }
    }

    /** 用小圆弧区分几何交叉和图中的连接点。 */
    private fun paintBridges(g: Graphics2D, colors: Palette, layout: UnderstandingGraphLayout, crossings: List<DiagramCrossing>,
        highlighted: Set<String>, visible: Rectangle2D?,
        choiceIds: Set<String>, focusedChoice: String?, thickness: (PlacedEdge) -> Float) {
        if (crossings.isEmpty()) return
        val byId = layout.edgesById
        for (crossing in crossings) {
            val point = crossing.point
            if (visible != null && !visible.intersects(point.x - 8, point.y - 8, 16.0, 16.0)) continue
            val top = if (priority(crossing.firstEdgeId, highlighted, choiceIds, focusedChoice) >
                priority(crossing.secondEdgeId, highlighted, choiceIds, focusedChoice))
                byId.getValue(crossing.firstEdgeId) else byId.getValue(crossing.secondEdgeId)
            val horizontal = top.segments.any { abs(it.y1 - it.y2) < 0.01 && abs(it.y1 - point.y) < 0.01 &&
                point.x > minOf(it.x1, it.x2) && point.x < maxOf(it.x1, it.x2) }
            val bridge = Path2D.Double().apply {
                if (horizontal) { moveTo(point.x - 5, point.y); quadTo(point.x, point.y - 7, point.x + 5, point.y) }
                else { moveTo(point.x, point.y - 5); quadTo(point.x + 7, point.y, point.x, point.y + 5) }
            }
            g.color = if (layout.clusters.any { it.bounds.contains(point) })
                UnderstandingUiStyle.group else background
            g.stroke = BasicStroke(maxOf(7f, thickness(top) + 3f), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
            if (horizontal) g.drawLine((point.x - 5).toInt(), point.y.toInt(), (point.x + 5).toInt(), point.y.toInt())
            else g.drawLine(point.x.toInt(), (point.y - 5).toInt(), point.x.toInt(), (point.y + 5).toInt())
            g.draw(bridge)
            g.color = when (top.edge.id) { focusedChoice -> colors.route; in choiceIds -> colors.choice
                in highlighted -> colors.route; else -> colors.edge }
            g.stroke = edgeStroke(top.edge.inferred == true, thickness(top))
            g.draw(bridge)
        }
    }

    private fun priority(id: String, route: Set<String>, choices: Set<String>, focused: String?): Int =
        when (id) { focused -> 3; in choices -> 2; in route -> 1; else -> 0 }

    /** 推断样式独立于关系类型和活动路径，动画仍使用原有叠加层。 */
    internal fun edgeStroke(inferred: Boolean, width: Float): BasicStroke =
        if (inferred) BasicStroke(width, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND,
            10f, floatArrayOf(5f, 4f), 0f)
        else if (width == NORMAL_WIDTH) normalStroke else BasicStroke(width, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)

    private fun paintEdgeLabel(g: Graphics2D, colors: Palette, label: String, bounds: Rectangle2D.Double, active: Boolean,
        candidate: Boolean, focused: Boolean) {
        val metrics = g.fontMetrics
        val w = bounds.width.toInt()
        val h = bounds.height.toInt()
        val x = bounds.x
        val y = bounds.y
        g.color = background
        g.fillRoundRect(x.toInt(), y.toInt(), w, h, 8, 8)
        g.color = when { focused -> colors.route; candidate -> colors.choice; active -> colors.route; else -> colors.label }
        if (candidate) {
            g.stroke = BasicStroke(if (focused) 2f else 1f)
            g.drawRoundRect(x.toInt(), y.toInt(), w, h, 8, 8)
        }
        g.drawString(label, x.toFloat() + 6, y.toFloat() + metrics.ascent + 2)
    }
}
