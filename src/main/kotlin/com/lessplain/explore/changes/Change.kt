package com.lessplain.explore.changes

import com.lessplain.model.SourceAnchor
import com.lessplain.storage.sha256

internal data class Versions(val base: String, val head: String) {
    val label get() = "${base.take(8)} → ${head.take(8)}"
}

internal data class Snapshot(val path: String, val before: String, val after: String, val versions: Versions) {
    val oldVersion by lazy { sha256(before) }
    val newVersion by lazy { sha256(after) }

    fun locate(source: SourceAnchor): DiffLocation? {
        if (source.path.replace('\\', '/') != path) return null
        val old = oldSide(source) ?: return null
        return focusLines(source, if (old) before else after, old)
    }

    fun oldSide(source: SourceAnchor): Boolean? = when (source.version.removePrefix("sha256:")) {
        newVersion -> false
        oldVersion -> true
        else -> null
    }

    fun overlaps(hunk: Hunk, source: SourceAnchor): Boolean = locate(source)?.overlaps(hunk) == true
}

internal data class DiffLocation(val lines: IntRange, val oldSide: Boolean, val column: Int) {
    fun overlaps(hunk: Hunk) = if (oldSide) intersects(hunk.old, hunk.removed) else intersects(hunk.new, hunk.added)

    private fun intersects(start: Int, count: Int) = count > 0 && start <= lines.last && start + count > lines.first
}

/** 外围文本只用于唯一定位，只有 focus 覆盖的源码行才归入当前问题。 */
private fun focusLines(anchor: SourceAnchor, content: String, oldSide: Boolean): DiffLocation? {
    if (anchor.text.isEmpty()) return null
    val offset = content.indexOf(anchor.text)
    if (offset < 0 || content.indexOf(anchor.text, offset + 1) >= 0) return null
    val begin = offset + (anchor.focusStart ?: 0)
    val end = offset + (anchor.focusEnd ?: anchor.text.length)
    if (begin !in offset until end || end > offset + anchor.text.length) return null
    var first = 1
    for (i in 0 until begin) if (content[i] == '\n') first++
    var last = first
    for (i in begin until end - 1) if (content[i] == '\n') last++
    return DiffLocation(first..last, oldSide, begin - content.lastIndexOf('\n', begin - 1) - 1)
}

internal data class Hunk(val old: Int, val removed: Int, val new: Int, val added: Int)

internal data class Change(val file: Snapshot, val hunk: Hunk, val nodes: List<String>) {
    val location get() = "${file.path}:${if (hunk.added > 0) hunk.new else hunk.old}"
    val delta get() = "−${hunk.removed}  +${hunk.added}"
    val summary by lazy {
        listOf(
            file.before.lineSequence().drop((hunk.old - 1).coerceAtLeast(0)).take(hunk.removed),
            file.after.lineSequence().drop((hunk.new - 1).coerceAtLeast(0)).take(hunk.added),
        ).joinToString("  →  ") { lines -> lines.joinToString(" ") { it.trim() }.take(98).ifEmpty { "∅" } }
    }
}

/** 仅同文件与锚点命中是互斥范围；未能核对版本的片段也留在前者中。 */
internal fun List<Change>.inScope(other: Boolean) = filter { it.nodes.isEmpty() == other }
