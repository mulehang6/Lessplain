package com.lessplain.explore.changes

/** 两边只扩展相同的上下文。即使附近还有改动，也不会把另一处改动带进片段视图。 */
internal data class DiffExcerpt(
    val before: String, val after: String,
    val oldStart: Int, val newStart: Int, val focusLine: Int,
)

internal fun Change.excerpt(): DiffExcerpt {
    fun lines(text: String) = if (text.isEmpty()) emptyList() else text.removeSuffix("\n").split('\n')
    val left = lines(file.before)
    val right = lines(file.after)
    // Git 的零行区间以插入点前一行为基准，非空区间使用一基行号。
    val oldIndex = if (hunk.removed == 0) hunk.old else hunk.old - 1
    val newIndex = if (hunk.added == 0) hunk.new else hunk.new - 1
    val oldEnd = oldIndex + hunk.removed
    val newEnd = newIndex + hunk.added
    var above = 0
    var below = 0
    while (above < minOf(3, oldIndex, newIndex) &&
        left[oldIndex - above - 1] == right[newIndex - above - 1]) above++
    while (below < minOf(3, left.size - oldEnd, right.size - newEnd) &&
        left[oldEnd + below] == right[newEnd + below]) below++
    fun part(text: String, lines: List<String>, start: Int, end: Int): String {
        if (start == end) return ""
        val newline = if (end < lines.size || text.endsWith('\n')) "\n" else ""
        return lines.subList(start, end).joinToString("\n") + newline
    }
    return DiffExcerpt(
        part(file.before, left, oldIndex - above, oldEnd + below),
        part(file.after, right, newIndex - above, newEnd + below),
        oldIndex - above + 1, newIndex - above + 1, above,
    )
}
