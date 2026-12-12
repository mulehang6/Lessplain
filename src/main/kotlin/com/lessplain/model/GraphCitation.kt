package com.lessplain.model

import kotlinx.serialization.Serializable

/** 仅引用原始版本；原图修改不移动引用，删除后由读取端明确提示。 */
@Serializable
data class GraphCitation(val recordId: String, val revision: Int, val nodeId: String)

internal fun UnderstandingGraph.evidenceFor(node: GraphNode): List<SourceAnchor> = buildList {
    node.anchor?.let(::add)
    for (item in evidence.filter { it.id in node.evidenceIds }) {
        add(item.anchor)
        addAll(item.dependencies)
    }
}.distinct()

internal fun SourceAnchor.sameExcerpt(other: SourceAnchor) =
    path == other.path && version.removePrefix("sha256:") == other.version.removePrefix("sha256:") &&
        text == other.text && (focusStart ?: 0) == (other.focusStart ?: 0) &&
        (focusEnd ?: text.length) == (other.focusEnd ?: other.text.length)
