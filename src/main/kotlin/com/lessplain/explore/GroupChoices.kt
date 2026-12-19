package com.lessplain.explore

import com.lessplain.diagram.geometry.PlacedCluster
import com.lessplain.model.GraphCluster

/** 按完整祖先链区分同名父层。折叠祖先只控制叶分组的显示，不触发重新排版。 */
internal data class GroupChoice(val title: String, val ids: List<String>) {
    override fun toString() = title
}

internal fun groupChoices(visible: List<PlacedCluster>, groups: List<GraphCluster>): List<GroupChoice> {
    val parents = groups.associate { it.id to it.parents.orEmpty() }
    val members = linkedMapOf<List<String>, MutableList<String>>()
    for (cluster in visible) {
        val path = parents[cluster.id].orEmpty()
        for (end in 1..path.size) members.getOrPut(path.take(end)) { mutableListOf() } += cluster.id
    }
    return members.map { (path, ids) -> GroupChoice("${path.joinToString("  ›  ")}   ·   ${ids.size} 组", ids) } +
        visible.map { GroupChoice(it.title, listOf(it.id)) }
}
