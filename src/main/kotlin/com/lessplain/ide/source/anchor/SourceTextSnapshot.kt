package com.lessplain.ide.source.anchor

import com.intellij.openapi.progress.ProgressManager
import com.lessplain.ide.source.EvidenceStatus
import com.lessplain.ide.source.LocatedSource
import com.lessplain.ide.source.LocationStatus
import com.lessplain.model.SourceAnchor
import com.lessplain.storage.sha256

/** 只在同一次后台读取中共享版本和行索引。文本匹配使用原始偏移，版本兼容两种换行。 */
internal class SourceTextSnapshot(val content: String) {
    private val normalized by lazy(LazyThreadSafetyMode.NONE) { content.replace("\r\n", "\n") }
    val version by lazy(LazyThreadSafetyMode.NONE) { sha256(normalized) }
    private val legacyVersion by lazy(LazyThreadSafetyMode.NONE) { sha256(normalized.replace("\n", "\r\n")) }
    private val lines by lazy(LazyThreadSafetyMode.NONE) {
        var offsets = IntArray(128)
        var size = 1
        var newline = content.indexOf('\n')
        while (newline >= 0) {
            if (size == offsets.size) {
                ProgressManager.checkCanceled()
                offsets = offsets.copyOf(size * 2)
            }
            offsets[size++] = newline + 1
            newline = content.indexOf('\n', newline + 1)
        }
        offsets.copyOf(size)
    }

    fun matchesVersion(supplied: String): Boolean {
        val expected = supplied.removePrefix("sha256:").lowercase()
        return expected == version || expected == legacyVersion
    }

    fun lineNumber(offset: Int): Int {
        val i = lines.binarySearch(offset)
        return if (i >= 0) i + 1 else -i - 1
    }

    /** 只有同版本才允许提示行消歧，片段可以跨行，第二个起点仍必须在提示行上。 */
    fun locate(
        anchor: SourceAnchor,
        symbolAt: (Int) -> String?,
        functionOffsets: (String) -> List<Int>,
    ): LocatedSource {
        ProgressManager.checkCanceled()
        val text = anchor.text
        if (text.isEmpty()) return LocatedSource(LocationStatus.UNRESOLVED, EvidenceStatus.UNKNOWN)
        val same = matchesVersion(anchor.version)
        val hint = anchor.lineHint
        if (same && hint != null && hint in 1..lines.size) {
            val start = lines[hint - 1]
            val end = lines.getOrNull(hint)?.minus(1) ?: content.length
            val window = content.substring(start, end + minOf(text.length, content.length - end))
            val first = window.indexOf(text)
            if (first >= 0) {
                if (window.indexOf(text, first + 1) >= 0) return ambiguous()
                return checked(anchor, symbolAt, start + first, same)
            }
        }
        val first = content.indexOf(text)
        if (first >= 0) {
            if (content.indexOf(text, first + 1) >= 0) return ambiguous()
            return checked(anchor, symbolAt, first, same)
        }
        val candidates = anchor.symbol?.let(functionOffsets).orEmpty().distinct().filter { it in content.indices }
        return when (candidates.size) {
            1 -> LocatedSource(LocationStatus.RELOCATED, EvidenceStatus.CHANGED, candidates.single())
            0 -> LocatedSource(LocationStatus.UNRESOLVED, EvidenceStatus.CHANGED)
            else -> LocatedSource(LocationStatus.AMBIGUOUS, EvidenceStatus.CHANGED)
        }
    }

    private fun ambiguous() = LocatedSource(LocationStatus.AMBIGUOUS, EvidenceStatus.UNKNOWN)

    private fun checked(anchor: SourceAnchor, symbolAt: (Int) -> String?, start: Int, same: Boolean): LocatedSource {
        val focus = start + (anchor.focusStart ?: 0)
        // 缩进处的 PSI 可能属于外层类，使用聚焦区域中第一个非空白字符。
        if (anchor.symbol != null) {
            val code = focus + anchor.focusedText.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)
            if (!symbolMatches(anchor.symbol, symbolAt(code))) {
                return LocatedSource(LocationStatus.UNRESOLVED, EvidenceStatus.UNKNOWN)
            }
        }
        return if (same) LocatedSource(LocationStatus.EXACT, EvidenceStatus.UNCHANGED, focus)
        else LocatedSource(LocationStatus.RELOCATED, EvidenceStatus.UNKNOWN, focus)
    }
}

internal fun matchAnchorText(anchor: SourceAnchor, content: String, symbolAt: (Int) -> String?): LocatedSource =
    matchAnchorText(anchor, content, symbolAt) { emptyList() }

internal fun matchAnchorText(
    anchor: SourceAnchor,
    content: String,
    symbolAt: (Int) -> String?,
    functionOffsets: (String) -> List<Int>,
): LocatedSource = SourceTextSnapshot(content).locate(anchor, symbolAt, functionOffsets)
