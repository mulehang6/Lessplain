package com.lessplain.diagram.render

import com.lessplain.diagram.geometry.ClusterConnection
import com.lessplain.diagram.geometry.FramePort
import com.lessplain.ui.components.UnderstandingUiStyle as Theme
import java.awt.BasicStroke
import java.awt.Graphics2D
import java.awt.geom.Ellipse2D
import java.awt.geom.Path2D

/** 折叠块覆盖节点和原始箭头，在真实穿框处补上出口圆点与入向箭头。 */
internal fun paintFramePorts(
    g: Graphics2D, links: Collection<ClusterConnection>, collapsed: Set<String>,
    highlighted: Set<String>, emphasized: String?, x: (Double) -> Int, y: (Double) -> Int, zoom: Double,
) {
    if (collapsed.isEmpty() || links.isEmpty()) return
    val size = (zoom * 12.0).coerceIn(4.0, 9.0)
    fun marker(p: FramePort, input: Boolean, active: Boolean) {
        val cx = x(p.point.x).toDouble()
        val cy = y(p.point.y).toDouble()
        val r = size * 0.32
        val shape = if (!input) Ellipse2D.Double(cx - r, cy - r, 2 * r, 2 * r)
        else Path2D.Double().apply {
            moveTo(cx, cy)
            val bx = cx - size * p.dx
            val by = cy - size * p.dy
            lineTo(bx - size * p.dy * 0.5, by + size * p.dx * 0.5)
            lineTo(bx + size * p.dy * 0.5, by - size * p.dx * 0.5)
            closePath()
        }
        g.color = Theme.canvas
        g.stroke = BasicStroke(1.6f)
        g.draw(shape)
        g.color = if (active) Theme.accent else Theme.foreground
        g.fill(shape)
    }
    fun draw(link: ClusterConnection) {
        val active = link.line.edge.id == emphasized || link.line.edge.id in highlighted
        if (link.from.id in collapsed) link.exit?.let { marker(it, false, active) }
        if (link.to.id in collapsed) link.entry?.let { marker(it, true, active) }
    }
    var focused: ClusterConnection? = null
    for (link in links) {
        if (link.line.edge.id == emphasized) focused = link else draw(link)
    }
    focused?.let(::draw)
}
