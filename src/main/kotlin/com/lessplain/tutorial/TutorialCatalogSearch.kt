package com.lessplain.tutorial

/** null 保留整篇结构；空集合只显示文件行；其余保留命中项及其祖先。 */
internal fun matchingTutorialOutline(
    record: TutorialRecord,
    outline: List<TutorialOutlineEntry>,
    annotations: List<TutorialAnnotation>,
    query: String,
): Set<String>? {
    if (query.isBlank() || record.title.contains(query, ignoreCase = true)) return null
    val byId = outline.associateBy { it.id }
    val matching = outline.filter { it.label.contains(query, ignoreCase = true) }.mapTo(linkedSetOf()) { it.id }
    val steps = tutorialSteps(record.markdown)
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
