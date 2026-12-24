package com.lessplain.model.graph

import com.lessplain.model.GraphNode
import com.lessplain.model.SourceAnchor
import com.lessplain.model.UnderstandingGraph

/** 节点自身的源码优先，其次按原图证据顺序查找。 */
internal fun UnderstandingGraph.sourceAnchor(node: GraphNode): SourceAnchor? =
    node.anchor ?: evidence.firstOrNull { it.id in node.evidenceIds }?.anchor
