package com.lessplain.diagram.geometry

import java.awt.geom.Path2D
import java.awt.geom.Rectangle2D
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** 绘制、裁剪和局部布线预留共用箭头几何。 */
internal fun edgeArrowPath(edge: PlacedEdge): Path2D.Double {
    val angle = atan2(edge.arrowDy, edge.arrowDx)
    return Path2D.Double().apply {
        moveTo(edge.arrowX, edge.arrowY)
        lineTo(edge.arrowX - 11 * cos(angle - 0.45), edge.arrowY - 11 * sin(angle - 0.45))
        moveTo(edge.arrowX, edge.arrowY)
        lineTo(edge.arrowX - 11 * cos(angle + 0.45), edge.arrowY - 11 * sin(angle + 0.45))
    }
}

/** 没有 ELK 标签边界的旧路径使用与绘制器相同的字体测量。 */
internal fun edgeLabelBounds(edge: PlacedEdge, label: String? = edge.layoutLabel): Rectangle2D.Double? {
    if (label == null) return null
    edge.labelBounds?.let { return it }
    val (width, height) = DiagramTextMetrics.edgeLabelSize(label)
    // 高亮后才出现的摘要没有排版占位。展开细讲、拖动及过渡帧都以当前线段为准。
    val line = if (edge.layoutLabel == null) edge.segments.maxByOrNull { it.length } else null
    val x = if (line == null) edge.labelX else (line.x1 + line.x2) / 2
    val y = if (line == null) edge.labelY else (line.y1 + line.y2) / 2
    return Rectangle2D.Double(x - width / 2, y - height / 2, width, height)
}

/** 非退化边界包含最宽的动画描边及抗锯齿余量。 */
internal fun edgePaintBounds(edge: PlacedEdge): Rectangle2D.Double {
    val bounds = Rectangle2D.Double().apply { setRect(edge.path.bounds2D) }
    bounds.add(edge.arrowPath.bounds2D)
    edge.resolvedLabelBounds?.let(bounds::add)
    return Rectangle2D.Double(bounds.x - 2.5, bounds.y - 2.5, bounds.width + 5, bounds.height + 5)
}
