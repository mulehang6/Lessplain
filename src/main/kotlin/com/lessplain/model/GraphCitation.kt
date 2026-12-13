package com.lessplain.model

import kotlinx.serialization.Serializable

/** 仅引用原始版本；原图修改不移动引用，删除后由读取端明确提示。 */
@Serializable
data class GraphCitation(val recordId: String, val revision: Int, val nodeId: String)

/** 扫描整图时只建一次证据索引，保持原图声明顺序和主锚点优先级。 */
internal fun UnderstandingGraph.evidenceByNode(): Map<String, List<SourceAnchor>> {
    val index = evidence.withIndex().associateBy { it.value.id }
    return nodes.associate { node ->
        val items = node.evidenceIds.mapNotNull(index::get).sortedBy { it.index }.map { it.value }
        node.id to node.sources(items)
    }
}

internal fun UnderstandingGraph.evidenceFor(node: GraphNode): List<SourceAnchor> =
    if (node.evidenceIds.isEmpty()) listOfNotNull(node.anchor)
    else node.sources(evidence.filter { it.id in node.evidenceIds })

private fun GraphNode.sources(items: List<Evidence>): List<SourceAnchor> = buildSet {
    anchor?.let(::add)
    for (item in items) {
        add(item.anchor)
        addAll(item.dependencies)
    }
}.toList()

internal fun SourceAnchor.sameExcerpt(other: SourceAnchor) =
    path == other.path && version.removePrefix("sha256:") == other.version.removePrefix("sha256:") &&
        text == other.text && (focusStart ?: 0) == (other.focusStart ?: 0) &&
        (focusEnd ?: text.length) == (other.focusEnd ?: other.text.length)
