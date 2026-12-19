package com.lessplain.tutorial.catalog

import com.lessplain.tutorial.TutorialAnnotation
import com.lessplain.tutorial.markdown.TutorialStep
import com.lessplain.tutorial.markdown.tutorialSteps

/** 文件内的稳定结构身份；追问归属于步骤或上一条问题，不复制回答正文。 */
internal data class TutorialOutlineEntry(val id: String, val parent: String?, val label: String, val readable: Boolean = true)

internal fun tutorialOutline(
    markdown: String,
    annotations: List<TutorialAnnotation>,
    steps: List<TutorialStep> = tutorialSteps(markdown),
): List<TutorialOutlineEntry> {
    val stepIds = steps.mapTo(hashSetOf(), TutorialStep::id)
    val questions = annotations.filter { it.kind == "question" && it.text.isNotBlank() && it.stepId in stepIds }
    val ids = questions.map { it.id }.toSet()
    return steps.map { step ->
        val title = markdown.substring(step.start, step.end).lineSequence().map(String::trim)
            .firstOrNull { it.isNotEmpty() }?.trimStart('#', ' ') ?: "讲解"
        TutorialOutlineEntry(step.id, null, title)
    } + questions.map {
        TutorialOutlineEntry("answer:${it.id}", it.parentId?.takeIf(ids::contains)?.let { id -> "answer:$id" } ?: it.stepId,
            it.text + if (it.status == "answered") "" else "（待回答）", it.status == "answered" && it.answer.isNotBlank())
    }
}
