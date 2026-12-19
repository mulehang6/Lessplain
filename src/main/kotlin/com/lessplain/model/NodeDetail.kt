package com.lessplain.model

/** 细节是节点已有源码的有序视图，不在图中创建节点、边或独立记录。 */
internal data class NodeDetail(val anchor: SourceAnchor, val description: String) {
    val title = description.lineSequence().first()
    private val line = anchor.lineHint?.plus(anchor.text.take(anchor.focusStart ?: 0).count { it == '\n' })
    val location = anchor.path.substringAfterLast('/').substringAfterLast('\\') +
        (line?.let { ":$it" } ?: "")
}

internal fun UnderstandingGraph.nodeDetails(): Map<String, List<NodeDetail>> {
    val index = evidence.associateBy { it.id }
    return buildMap {
        for (node in nodes) {
            if (node.kind == "placeholder") continue
            val items = node.evidenceIds.mapNotNull(index::get)
            val rows = mutableListOf<NodeDetail>()
            fun append(anchor: SourceAnchor, note: String? = null) {
                val description = note?.trim()?.takeIf(String::isNotEmpty)
                    ?: anchor.focusedText.lineSequence().map(String::trim).firstOrNull(String::isNotEmpty)
                    ?: anchor.path
                rows += NodeDetail(anchor, description)
            }
            items.forEach { append(it.anchor, it.note) }
            val anchors = buildList {
                node.anchor?.let(::add)
                items.forEach { addAll(it.dependencies) }
            }
            for (anchor in anchors) if (rows.none { it.anchor.sameExcerpt(anchor) }) append(anchor)
            if (rows.isNotEmpty()) put(node.id, rows.distinct())
        }
    }
}
