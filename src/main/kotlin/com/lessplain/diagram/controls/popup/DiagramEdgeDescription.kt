package com.lessplain.diagram.controls.popup

import com.lessplain.model.GraphEdge
import com.lessplain.model.SourceAnchor
import com.lessplain.model.UnderstandingGraph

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

/** 完整依据只在用户主动打开详情时展开，源数据不做截断。 */
internal fun edgeEvidenceText(edge: GraphEdge, graph: UnderstandingGraph): String = buildString {
    appendLine(edgeRelationship(edge, graph))
    if (edge.inferred == true) appendLine("推断")
    edge.summary?.takeIf(String::isNotBlank)?.let { appendLine(); appendLine(it) }
    edge.condition?.takeIf(String::isNotBlank)?.let { appendLine(); appendLine("条件：$it") }
    edge.coverage?.takeIf(String::isNotBlank)?.let { appendLine(); appendLine("完整说明"); appendLine(it) }
    val evidence = graph.evidence.filter { it.id in edge.evidenceIds }
    evidence.forEach {
        appendLine(); appendLine("关联证据：${it.id}")
        appendAnchor(it.anchor)
        it.note?.let { note -> appendLine(note) }
        it.dependencies.forEach { dependency -> appendLine("依赖证据"); appendAnchor(dependency) }
    }
    if (evidence.isEmpty() && edge.coverage.isNullOrBlank()) {
        appendLine(); appendLine("没有附加源码依据")
    }
}

private fun StringBuilder.appendAnchor(anchor: SourceAnchor) {
    appendLine(anchor.path + (anchor.symbol?.let { " / $it" } ?: ""))
    appendLine(anchor.text)
}
