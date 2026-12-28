package com.lessplain.model.graph

/** 传给布局前端的分组身份、标题及节点范围。 */
internal data class DiagramCluster(
    val id: String,
    val title: String,
    val nodeIds: Set<String>,
    val pathGroup: Boolean = false,
)
