package com.lessplain.diagram

import com.lessplain.diagram.geometry.PlacedEdge
import com.lessplain.diagram.geometry.UnderstandingGraphLayout
import com.lessplain.diagram.layout.graphBounds

/** 离屏描边测试只提供连线，使用与画布一致的交叉索引。 */
internal fun edgeLayout(edges: List<PlacedEdge>) =
    UnderstandingGraphLayout(emptyMap(), edges, graphBounds(emptyList(), edges))
