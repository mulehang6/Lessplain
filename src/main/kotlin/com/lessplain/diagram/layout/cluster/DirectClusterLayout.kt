package com.lessplain.diagram.layout.cluster

import com.lessplain.diagram.geometry.DiagramTextMetrics
import com.lessplain.diagram.geometry.LayoutDirection
import com.lessplain.diagram.geometry.PlacedEdge
import com.lessplain.diagram.geometry.PlacedNode
import com.lessplain.diagram.geometry.UnderstandingGraphLayout
import com.lessplain.diagram.geometry.roundedEdgePath
import com.lessplain.diagram.layout.DiagramLayoutInput
import com.lessplain.diagram.layout.chainLayout
import com.lessplain.diagram.layout.graphBounds
import com.lessplain.diagram.routing.DIAGRAM_LANE_GAP
import com.lessplain.diagram.routing.clusterRouteDefects
import com.lessplain.model.GraphEdge
import java.awt.geom.Point2D
import java.awt.geom.Rectangle2D

/** 直接求解常见组内拓扑。保留完整求解器处理回边、交叉分支以及端口或标签不足的场景。 */
internal fun directClusterLayout(input: DiagramLayoutInput): UnderstandingGraphLayout? =
    chainLayout(input) ?: splitJoinLayout(input)

/** 单次分叉再汇合。每条分支可以直达汇合点，或经过一个处理节点，分叉前允许一个入口。 */
private fun splitJoinLayout(input: DiagramLayoutInput): UnderstandingGraphLayout? {
    val graph = input.graph
    if (graph.nodes.size !in 3..9 || graph.nodes.any { it.kind == "question" }) return null
    val nodes = graph.nodes.associateBy { it.id }
    if (nodes.size != graph.nodes.size || graph.edges.any { it.from !in nodes || it.to !in nodes }) return null
    val outgoing = graph.edges.groupBy { it.from }
    val incoming = graph.edges.groupBy { it.to }
    val split = outgoing.filterValues { it.size > 1 }.keys.singleOrNull() ?: return null
    val join = incoming.filterValues { it.size > 1 }.keys.singleOrNull() ?: return null
    if (split == join || join in outgoing) return null
    val prefix = incoming[split]?.singleOrNull()
    if (prefix != null && prefix.from in incoming) return null
    val exits = outgoing.getValue(split)
    if (exits.size !in 2..6 || exits.map { it.to }.distinct().size != exits.size) return null
    val branches = exits.filterNot { it.to == join }
    if (branches.any { outgoing[it.to]?.singleOrNull()?.to != join }) return null
    if (nodes.size != branches.size + (if (prefix == null) 2 else 3)) return null

    // 第一个分支靠近中线，后续分支向两侧交替扩展。直达线穿过列间的独立空隙。
    val tracks = ArrayDeque<GraphEdge>()
    branches.forEachIndexed { index, edge ->
        if (index > 0 && index % 2 == 0) tracks.addFirst(edge) else tracks.addLast(edge)
    }
    exits.firstOrNull { it.to == join }?.let { tracks.add(tracks.size / 2, it) }
    val axes = BranchAxes(input)
    val step = DIAGRAM_LANE_GAP
    val gap = if (axes.vertical) 78.0 else 8 * step
    val clear = maxOf(gap, step * (tracks.size + 3))
    fun spacing(edges: List<GraphEdge>): Double {
        val label = edges.maxOfOrNull(axes::labelLength) ?: 0.0
        return clear + if (label > 0.0) gap + label else 0.0
    }
    val splitStart = if (prefix == null) 0.0 else axes.length(prefix.from) + spacing(listOf(prefix))
    val splitEnd = splitStart + axes.length(split)
    val branchStart = splitEnd + spacing(branches)
    val endings = branches.associate { it.to to outgoing.getValue(it.to).single() }
    val joinStart = branchStart + endings.keys.maxOf(axes::length) + spacing(endings.values.toList())

    var bottom = 0.0
    val centers = tracks.map { edge ->
        val depth = maxOf(if (edge.to == join) 0.0 else axes.depth(edge.to),
            axes.labelDepth(edge), endings[edge.to]?.let(axes::labelDepth) ?: 0.0)
        val center = bottom + depth / 2
        bottom += depth + if (edge.to == join) 42 else 52
        center
    }
    val target = (centers.first() + centers.last()) / 2
    // 纵向从第一列引入，横向让两端对齐。端口顺序与分支顺序一致，外侧先转弯。
    val source = if (axes.vertical) centers.first() + step * tracks.lastIndex else target
    val placed = linkedMapOf<String, PlacedNode>()
    val lines = hashMapOf<String, PlacedEdge>()
    fun place(id: String, u: Double, v: Double) {
        val (w, h) = input.nodeSizes.getValue(id)
        val p = axes.point(u, v - axes.depth(id) / 2)
        placed[id] = PlacedNode(nodes.getValue(id), Rectangle2D.Double(p.x, p.y, w, h), input.nodeFont)
    }
    fun connect(edge: GraphEdge, start: Double, from: Double, turn: Double, track: Double,
        bend: Double, to: Double, end: Double) {
        val endPoint = axes.point(end, to)
        val path = roundedEdgePath(listOf(axes.point(start, from), axes.point(turn, from), axes.point(turn, track),
            axes.point(bend, track), axes.point(bend, to), endPoint))
        val mid = axes.point((turn + bend) / 2, track)
        val box = axes.label(edge)?.let { (w, h) -> Rectangle2D.Double(mid.x - w / 2, mid.y - h / 2, w, h) }
        val arrow = axes.point(1.0, 0.0)
        lines[edge.id] = PlacedEdge(edge, path, endPoint.x, endPoint.y, arrow.x, arrow.y, mid.x, mid.y, box,
            reserveSummary = box != null && edge.condition.isNullOrBlank())
    }
    place(split, splitStart, source)
    place(join, joinStart, target)
    if (prefix != null) {
        place(prefix.from, 0.0, source)
        val start = axes.length(prefix.from)
        connect(prefix, start, source, start, source, splitStart, source, splitStart)
    }
    for ((i, edge) in tracks.withIndex()) {
        val offset = (i - tracks.lastIndex / 2.0) * step * 2
        val from = source + offset
        val to = target + offset
        val track = centers[i]
        fun turn(v: Double) = 24.0 + (if (track < v) i else tracks.lastIndex - i) * step
        val a = splitEnd + turn(from)
        val b = joinStart - turn(to)
        if (edge.to == join) {
            connect(edge, splitEnd, from, a, track, b, to, joinStart)
        } else {
            place(edge.to, branchStart, track)
            connect(edge, splitEnd, from, a, track, branchStart, track, branchStart)
            val start = branchStart + axes.length(edge.to)
            connect(endings.getValue(edge.to), start, track, start, track, b, to, joinStart)
        }
    }
    if (lines.size != graph.edges.size || placed.size != graph.nodes.size) return null
    val edges = graph.edges.map { lines.getValue(it.id) }
    val result = UnderstandingGraphLayout(placed, edges, graphBounds(placed.values, edges))
    return result.takeIf { clusterRouteDefects(it) == 0 }
}

/** 沿阅读方向计算间距，绘制前换回画布坐标，文字始终保持正向。 */
internal class BranchAxes(private val input: DiagramLayoutInput) {
    val vertical = input.direction == LayoutDirection.VERTICAL
    private val labels = input.graph.edges.mapNotNull { edge ->
        input.edgeLabels[edge.id]?.let { edge.id to DiagramTextMetrics.edgeLabelSize(it) }
    }.toMap()

    fun point(u: Double, v: Double) = if (vertical) Point2D.Double(v, u) else Point2D.Double(u, v)
    private fun along(size: Pair<Double, Double>) = if (vertical) size.second else size.first
    private fun across(size: Pair<Double, Double>) = if (vertical) size.first else size.second
    fun length(id: String) = along(input.nodeSizes.getValue(id))
    fun depth(id: String) = across(input.nodeSizes.getValue(id))
    fun label(edge: GraphEdge) = labels[edge.id]
    fun labelLength(edge: GraphEdge) = label(edge)?.let(::along) ?: 0.0
    fun labelDepth(edge: GraphEdge) = label(edge)?.let(::across) ?: 0.0
}
