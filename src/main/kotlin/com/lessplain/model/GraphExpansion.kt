package com.lessplain.model

import kotlinx.serialization.Serializable

/** 创建时的父图版本永久保留。显示名和数组下标都不参与入口身份。 */
@Serializable
data class ExpansionRef(val recordId: String, val revision: Int, val kind: String, val id: String) {
    fun checkParent(parent: UnderstandingRecord) {
        requireInput(parent.id == recordId, "展开来源与父图不一致")
        if (parent.revision != revision) throw UnderstandingRevisionConflict(parent.revision)
        requireInput(when (kind) {
            "node" -> parent.graph.nodes.any { it.id == id && it.kind != "placeholder" }
            "edge" -> parent.graph.edges.any { it.id == id }
            else -> false
        }, "展开入口不存在：$kind / $id")
    }
}

/** Git 来源与图修订号分开。未知状态不推断为干净工作区。 */
data class GraphBasis(
    val kind: String,
    val savedAt: Long,
    val commit: String? = null,
    val base: String? = null,
    val head: String? = null,
    val dirty: Boolean? = null,
)

/** 保存时间取自版本元数据，旧记录只展示原创建时间。 */
internal fun GraphBasis?.summary(createdAt: Long): String {
    val date = java.time.Instant.ofEpochMilli(this?.savedAt ?: createdAt)
        .atZone(java.time.ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
    val ref = when (this?.kind) {
        "comparison" -> "${base?.take(7)} → ${head?.take(7)}"
        else -> this?.commit?.take(7) ?: return date
    }
    return "$date · $ref" + if (dirty == true) "（保存时有未提交更改）" else ""
}
