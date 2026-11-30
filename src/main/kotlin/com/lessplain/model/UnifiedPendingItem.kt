package com.lessplain.model

/** 图和教程的待答问题快照。 */
internal enum class PendingSourceKind { GRAPH_QUESTION, TUTORIAL_QUESTION }

internal data class UnifiedPendingItem(
    val id: String,
    val kind: PendingSourceKind,
    val title: String,
    val locationLabel: String,
    val questionText: String,
    val graphScopeId: String? = null,
    val tutorialId: String? = null,
    val contextId: String? = null,
)
