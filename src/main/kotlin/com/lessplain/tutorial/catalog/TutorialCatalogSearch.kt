package com.lessplain.tutorial.catalog

import com.lessplain.tutorial.TutorialAnnotation
import com.lessplain.tutorial.TutorialRecord
import com.lessplain.tutorial.markdown.TutorialStep
import com.lessplain.tutorial.markdown.tutorialSteps

/** null 保留整篇结构；空集合只显示文件行；其余保留命中项及其祖先。 */
internal fun matchingTutorialOutline(
    record: TutorialRecord,
    outline: List<TutorialOutlineEntry>,
    annotations: List<TutorialAnnotation>,
    query: String,
    steps: List<TutorialStep>,
): Set<String>? {
    if (query.isBlank() || record.title.contains(query, ignoreCase = true)) return null
    val byId = outline.associateBy { it.id }
    val matching = outline.filter { it.label.contains(query, ignoreCase = true) }.mapTo(linkedSetOf()) { it.id }
    for (step in steps) {
        val body = record.markdown.substring(step.start, step.end)
        if (body.contains(query, ignoreCase = true)) matching += step.id
    }
    for (annotation in annotations) {
        val id = "answer:${annotation.id}"
        if (id in byId && annotation.answer.contains(query, ignoreCase = true)) matching += id
    }
    for (id in matching.toList()) {
        generateSequence(byId[id]?.parent) { byId[it]?.parent }.forEach { matching += it }
    }
    return matching
}

/** 目录搜索允许匹配步骤之前的介绍，共用同一份已解析的步骤。 */
internal fun searchTutorialOutline(
    record: TutorialRecord,
    annotations: List<TutorialAnnotation>,
    query: String,
): Pair<List<TutorialOutlineEntry>, Set<String>?>? {
    val markdown = record.markdown
    val steps = tutorialSteps(markdown)
    val entries = tutorialOutline(markdown, annotations, steps)
    val matches = matchingTutorialOutline(record, entries, annotations, query, steps)
    if (matches?.isEmpty() == true) {
        val introEnd = steps.firstOrNull()?.markerStart ?: markdown.length
        if (!markdown.substring(0, introEnd).contains(query, ignoreCase = true)) return null
    }
    return entries to matches
}
