package com.lessplain.tutorial.catalog

import com.lessplain.tutorial.TutorialAnnotation
import com.lessplain.tutorial.TutorialRecord
import com.lessplain.tutorial.markdown.TutorialStep
import com.lessplain.tutorial.markdown.tutorialSteps

/** 同一目录树中的搜索和多处教程引用共用大纲。正文或批注变更后更新对应条目。 */
internal class TutorialCatalogSearch(private val annotations: (String) -> List<TutorialAnnotation>) {
    private val outlines = mutableMapOf<String, Outline>()

    fun refresh(records: List<TutorialRecord>) {
        outlines.keys.retainAll(records.mapTo(hashSetOf(), TutorialRecord::id))
        for (record in records) {
            val notes = annotations(record.id)
            val previous = outlines[record.id]?.takeIf { it.markdown == record.markdown }
            if (previous == null || previous.annotations != notes) {
                val steps = previous?.steps ?: tutorialSteps(record.markdown)
                outlines[record.id] = Outline(record.markdown, notes, steps)
            }
        }
    }

    /** 匹配标题时显示整篇，只有介绍命中时仅显示文件行。 */
    fun find(record: TutorialRecord, query: String): Pair<List<TutorialOutlineEntry>, Set<String>?>? {
        val outline = outlines.getValue(record.id)
        if (query.isBlank() || record.title.contains(query, ignoreCase = true)) return outline.entries to null
        val matches = outline.matching(query)
        if (matches.isEmpty()) {
            val introEnd = outline.steps.firstOrNull()?.markerStart ?: outline.markdown.length
            if (!outline.markdown.substring(0, introEnd).contains(query, ignoreCase = true)) return null
        }
        return outline.entries to matches
    }

    private class Outline(
        val markdown: String,
        val annotations: List<TutorialAnnotation>,
        val steps: List<TutorialStep>,
    ) {
        val entries = tutorialOutline(markdown, annotations, steps)
        private val byId = entries.associateBy(TutorialOutlineEntry::id)

        fun matching(query: String): Set<String> {
            val matches = entries.filter { it.label.contains(query, ignoreCase = true) }.mapTo(linkedSetOf()) { it.id }
            for (step in steps) {
                if (markdown.substring(step.start, step.end).contains(query, ignoreCase = true)) matches += step.id
            }
            for (annotation in annotations) {
                val id = "answer:${annotation.id}"
                if (id in byId && annotation.answer.contains(query, ignoreCase = true)) matches += id
            }
            for (id in matches.toList()) {
                generateSequence(byId[id]?.parent) { byId[it]?.parent }.forEach { matches += it }
            }
            return matches
        }
    }
}
