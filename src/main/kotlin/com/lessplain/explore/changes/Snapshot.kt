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
}

internal data class DiffLocation(val lines: IntRange, val oldSide: Boolean, val column: Int)

/** 外围文本只用于唯一定位，在对应版本中计算关注区间的起始列和行范围。 */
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
