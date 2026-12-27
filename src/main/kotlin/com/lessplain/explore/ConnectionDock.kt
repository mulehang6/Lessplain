package com.lessplain.explore

import com.lessplain.diagram.geometry.ClusterConnection
import com.lessplain.diagram.viewport.moveCameraTo
import com.lessplain.model.GraphEdge
import com.lessplain.model.UnderstandingGraph
import java.awt.geom.Rectangle2D
import javax.swing.DefaultListModel
import javax.swing.JTextField

/** 同一对节点上的控制流、调用与数据流分开列出。预览不改写选路和源码位置。 */
internal fun ReadingDock.connections(scope: List<String>, back: () -> Unit) {
    val layout = diagram.layout
    val graph = record.graph
    val all = layout.connections.values.toList()
    val field = JTextField().apply {
        putClientProperty("JTextField.placeholderText", "搜索分组、节点或关系")
    }
    val model = DefaultListModel<String>()
    val list = rows(model)
    var scoped = scope.isNotEmpty()
    val summary = label("")
    lateinit var scopeButton: javax.swing.JButton
    var visible = emptyList<ClusterConnection>()
    fun selected() = visible.getOrNull(list.selectedIndex)
    fun jump(to: Boolean) {
        val edge = selected()?.line?.edge ?: return
        layers.jump(if (to) edge.to else edge.from)
    }
    val fit = button("查看全线") {
        val id = selected()?.line?.edge?.id ?: return@button
        val current = diagram.layout
        val link = current.connections[id] ?: return@button
        if (diagram.width <= 0 || diagram.height <= 0) return@button
        val bounds = Rectangle2D.Double().apply { setRect(link.line.paintBounds) }
        // 使用当前路径，兼容面板打开期间的拖动或方向切换；不展开手动折叠的分组。
        bounds.add(current.nodes.getValue(link.line.edge.from).bounds)
        bounds.add(current.nodes.getValue(link.line.edge.to).bounds)
        val margin = if (diagram.minimap.isVisible) diagram.minimap.width + 24 else 40
        diagram.zoom = minOf(1.0, (diagram.width - 2.0 * margin).coerceAtLeast(100.0) / bounds.width,
            (diagram.height - 2.0 * (diagram.controls.y + diagram.controls.height) - 56).coerceAtLeast(80.0) / bounds.height)
        diagram.moveCameraTo(bounds.centerX, bounds.centerY)
    }
    val from = button("到起点") { jump(false) }
    val to = button("到终点") { jump(true) }
    fun select() {
        val selected = selected()
        layers.highlightedLink = selected?.line?.edge?.id
        fit.isEnabled = selected != null
        from.isEnabled = selected != null
        to.isEnabled = selected != null
        summary.text = "${visible.size} 条"
        summary.toolTipText = "鼠标悬停或选择列表项可在小地图查看整条线"
    }
    val labels = all.associate { link ->
        val edge = link.line.edge
        val text = listOfNotNull("${link.from.title} → ${link.to.title}", edgeRelationship(edge, graph),
            edge.condition, edge.summary, if (edge.inferred == true) "推断" else null).joinToString("    ·    ")
        edge.id to text
    }
    fun refresh() {
        val term = field.text.trim()
        visible = all.filter { link ->
            (!scoped || link.from.id in scope || link.to.id in scope) &&
                labels.getValue(link.line.edge.id).contains(term, ignoreCase = true)
        }
        scopeButton.text = if (scoped) "看全部" else "仅本组"
        scopeButton.toolTipText = scopeButton.text
        scopeButton.getAccessibleContext().accessibleName = scopeButton.text
        model.clear()
        model.addAll(visible.map { labels.getValue(it.line.edge.id) })
        if (visible.isNotEmpty()) list.selectedIndex = 0
        select()
    }
    list.addListSelectionListener { if (!it.valueIsAdjusting) select() }
    list.open { jump(true) }
    field.onText(::refresh)
    field.addActionListener { jump(true) }
    scopeButton = button("看全部") { scoped = !scoped; refresh() }
    scopeButton.isEnabled = scope.isNotEmpty()
    refresh()
    showContent(scroller(list), buttons(button("返回") { layers.highlightedLink = null; back() }, fit, from, to),
        row(field, summary, scopeButton))
}

/** 跨组关系列表使用本地化类型和端点名称。 */
internal fun edgeRelationship(edge: GraphEdge, graph: UnderstandingGraph): String {
    val relation = when (edge.relation) {
        "control_flow" -> "执行顺序"
        "call" -> "调用"
        "data_flow" -> "数据传递"
        "dependency" -> "依赖"
        "structure" -> "包含"
        else -> "关系"
    }
    fun label(id: String) = graph.nodes.firstOrNull { it.id == id }?.label ?: id
    return "$relation：${label(edge.from)} → ${label(edge.to)}"
}
