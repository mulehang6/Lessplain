package com.lessplain.tutorial.markdown

import com.lessplain.tutorial.TutorialAnnotation
import com.lessplain.tutorial.TutorialResourceState
import com.lessplain.tutorial.tutorialRequire

/** 讲解点属于原正文；稳定标记与主锚点不依赖段落、行号或普通链接的先后。 */
internal data class TutorialStep(
    val id: String,
    val sourceId: String?,
    val markerStart: Int,
    val start: Int,
    val end: Int,
    val answerId: String? = null,
) {
    val range get() = start until end
}

/** 回答引用持久问答；按追问树的先序排列，结构层级与气泡前后导航使用同一顺序。 */
internal fun tutorialReadingSteps(markdown: String, annotations: List<TutorialAnnotation>): List<TutorialStep> =
    tutorialReadingSteps(tutorialSteps(markdown), annotations)

/** 仅批注变化时复用原文的语法结构和范围。 */
internal fun tutorialReadingSteps(steps: List<TutorialStep>, annotations: List<TutorialAnnotation>): List<TutorialStep> {
    val notesByStep = annotations.asSequence()
        .filter { it.status == "answered" && it.answer.isNotBlank() }
        .groupBy(TutorialAnnotation::stepId)
    if (notesByStep.isEmpty()) return steps
    return steps.flatMap { step ->
        val notes = notesByStep[step.id].orEmpty()
        val ids = notes.map { it.id }.toSet()
        val children = notes.groupBy { it.parentId?.takeIf(ids::contains) }
        val ordered = mutableListOf(step)
        fun append(parent: String?) {
            children[parent].orEmpty().forEach { note ->
                ordered.add(step.copy(id = "answer:${note.id}", sourceId = note.stepSourceId ?: step.sourceId, answerId = note.id))
                append(note.id)
            }
        }
        append(null)
        ordered
    }
}

internal fun tutorialSteps(markdown: String, strict: Boolean = false): List<TutorialStep> {
    if (!markdown.contains("<!-- lessplain:step")) return emptyList()
    return tutorialSteps(markdown, parseMarkdown(markdown), strict)
}

private fun tutorialSteps(markdown: String, blocks: List<MarkdownContent>, strict: Boolean = false): List<TutorialStep> {
    val markers = blocks.filter { it.kind == "step" }
    val pattern = Regex("<!-- lessplain:step ([A-Za-z0-9_.-]+)(?: source=(src_[A-Za-z0-9_-]+))? -->")
    val steps = markers.mapIndexedNotNull { index, block ->
        val match = pattern.matchEntire(markdown.substring(block.start, block.end).trim())
        if (match == null) {
            tutorialRequire(!strict, "INVALID_STEP", "markdown", "讲解点格式应为 <!-- lessplain:step 稳定ID source=src_ID -->，无源码时省略 source")
            return@mapIndexedNotNull null
        }
        val end = markers.getOrNull(index + 1)?.start ?: markdown.length
        if (strict) tutorialRequire(markdown.substring(block.end, end).isNotBlank(), "EMPTY_STEP", "markdown", "讲解点需要正文")
        TutorialStep(match.groupValues[1], match.groupValues[2].ifEmpty { null }, block.start, block.end, end)
    }
    if (strict) uniqueIds(steps.map { it.id }, "markdown.steps")
    return steps
}

internal data class TutorialMarkdownReferences(val steps: List<TutorialStep>, val sourceIds: List<String>)

/** 一次解析同时准备稳定讲解点和来源清单。 */
internal fun tutorialMarkdownReferences(markdown: String): TutorialMarkdownReferences {
    val blocks = parseMarkdown(markdown)
    val steps = tutorialSteps(markdown, blocks)
    val sourceIds = buildSet {
        blocks.forEach { block ->
            block.text.styles.mapNotNullTo(this) { style ->
                style.href?.takeIf { it.startsWith("lessplain://source/") }?.substringAfterLast('/')
            }
        }
        steps.mapNotNullTo(this, TutorialStep::sourceId)
        blocks.mapNotNullTo(this, MarkdownContent::sourceId)
    }
    return TutorialMarkdownReferences(steps, sourceIds.toList())
}

internal fun tutorialSourceIds(markdown: String): List<String> = tutorialMarkdownReferences(markdown).sourceIds

/** 整点移动时按稳定身份迁移批注，重复引文也不会落到另一个讲解点。 */
internal class TutorialStepRelocation(
    private val before: String,
    private val after: String,
    nextSteps: List<TutorialStep>,
) {
    private val oldSteps by lazy(LazyThreadSafetyMode.NONE) { tutorialSteps(before) }
    private val newSteps by lazy(LazyThreadSafetyMode.NONE) { nextSteps.groupBy(TutorialStep::id) }

    /** 整步迁移优先，普通编辑后只重新关联唯一出现的引文。 */
    fun relocate(note: TutorialAnnotation, offset: Int, removed: Int, inserted: Int): TutorialAnnotation {
        var relocated = move(note) ?: relocateAnnotation(note, offset, removed, inserted)
        if (!note.orphaned && relocated.orphaned) {
            relocated = relocated.copy(relocatable = occurrences(before, note.quote).size == 1)
        }
        val found = if (relocated.orphaned) occurrences(after, relocated.quote) else emptyList()
        return if (relocated.relocatable && found.size == 1) {
            val start = found.single()
            relocated.copy(start = start, end = start + relocated.quote.length, orphaned = false, relocatable = false)
        } else relocated
    }

    fun move(note: TutorialAnnotation): TutorialAnnotation? {
        if (note.orphaned) return null
        val old = oldSteps.singleOrNull { note.start >= it.start && note.end <= it.end } ?: return null
        val next = newSteps[old.id]?.singleOrNull() ?: return null
        if (before.substring(old.start, old.end).trimEnd() != after.substring(next.start, next.end).trimEnd()) return null
        val start = next.start + note.start - old.start
        val end = start + note.end - note.start
        if (end > after.length || after.substring(start, end) != note.quote) return null
        return note.copy(start = start, end = end)
    }
}

internal fun occurrences(text: String, query: String): List<Int> {
    if (query.isEmpty()) return emptyList()
    val result = mutableListOf<Int>()
    var start = text.indexOf(query)
    while (start >= 0) { result += start; start = text.indexOf(query, start + 1) }
    return result
}

/** 源码上下文、正文引用和资源图共同决定教程引用的来源。 */
internal fun tutorialSourceIds(contextSources: List<String>, markdownSources: List<String>, state: TutorialResourceState): List<String> = (
    contextSources + markdownSources +
        state.diagrams.flatMap { diagram -> diagram.graph.nodes.mapNotNull { it.sourceId } + diagram.graph.evidence.flatMap { listOf(it.sourceId) + it.dependencySourceIds } }
    ).distinct()
