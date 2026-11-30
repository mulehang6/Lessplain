package com.lessplain.tutorial.persistence

import com.lessplain.tutorial.markdown.parseMarkdown
import com.lessplain.tutorial.markdown.TutorialStep
import com.lessplain.tutorial.markdown.tutorialSteps

/** 写入回执保留本次受影响的稳定步 ID，重试不会用后续正文重新计算。 */
internal data class TutorialUnreadScope(
    val stepIds: Set<String> = emptySet(),
    val file: Boolean = false,
    val removedStepIds: Set<String> = emptySet(),
)

internal fun tutorialUnreadEdit(before: String, after: String): TutorialUnreadScope {
    val oldSteps = tutorialSteps(before)
    val newSteps = tutorialSteps(after)
    fun parts(text: String, steps: List<TutorialStep>) =
        steps.associate { it.id to text.substring(it.markerStart, it.end).trimEnd() }
    val old = parts(before, oldSteps)
    val current = parts(after, newSteps)
    return TutorialUnreadScope(
        current.keys.filterTo(linkedSetOf()) { current[it] != old[it] },
        before.take(oldSteps.firstOrNull()?.markerStart ?: before.length).trimEnd() !=
            after.take(newSteps.firstOrNull()?.markerStart ?: after.length).trimEnd(),
        old.keys - current.keys,
    )
}

internal fun tutorialUnreadResource(markdown: String, kind: String, id: String): TutorialUnreadScope {
    val references = parseMarkdown(markdown).filter { it.kind == kind && it.resourceId == id }
    val steps = tutorialSteps(markdown)
    return TutorialUnreadScope(
        steps.filter { step -> references.any { it.start in step.range } }.mapTo(linkedSetOf()) { it.id },
        references.any { it.start < (steps.firstOrNull()?.markerStart ?: markdown.length) },
    )
}
