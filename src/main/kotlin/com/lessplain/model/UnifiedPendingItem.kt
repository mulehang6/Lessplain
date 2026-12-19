package com.lessplain.model

/** 图的待答问题快照。 */
internal data class UnifiedPendingItem(
    val id: String,
    val title: String,
    val locationLabel: String,
    val questionText: String,
    val graphScopeId: String? = null,
    val contextId: String? = null,
)
