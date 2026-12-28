package com.lessplain.diagram.geometry

import java.awt.Font
import java.awt.image.BufferedImage
import java.text.BreakIterator
import java.util.Collections
import java.util.Locale
import javax.swing.UIManager

/** 测量图中文字，不依赖活动画布的图形上下文。 */
internal object DiagramTextMetrics {
    private enum class Kind { LINES, NODE, QUESTION, EDGE }
    private data class Key(val text: String, val font: Font, val width: Int, val kind: Kind)
    // 标题来自用户输入。切换大型项目后也只保留最近用过的测量值。
    private fun <V> cache(limit: Int): MutableMap<Key, V> = Collections.synchronizedMap(
        object : LinkedHashMap<Key, V>(128, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, V>?) = size > limit
        },
    )
    private val lineCache = cache<List<String>>(2048)
    private val sizeCache = cache<Pair<Double, Double>>(1024)
    private val fontCache = Collections.synchronizedMap(
        object : LinkedHashMap<Font, java.awt.FontMetrics>(8, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Font, java.awt.FontMetrics>?) = size > 16
        },
    )

    /** 历史页和结果通知只准备字体与断行服务，不为尚未打开的图启动 ELK。 */
    fun prepare() {
        val font = font()
        lines("代码 Code", 220, font)
        metrics(font.deriveFont(Font.BOLD)).stringWidth("分组 Group")
    }

    fun elide(text: String, available: Int, metrics: java.awt.FontMetrics): String {
        if (metrics.stringWidth(text) <= available) return text
        if (metrics.stringWidth("…") > available) return ""
        // 只在码点边界查找能容纳的最长前缀，避免逐字符删减长问题标题。
        var lower = 0
        var upper = text.codePointCount(0, text.length)
        while (lower < upper) {
            val middle = (lower + upper + 1) / 2
            val prefix = text.substring(0, text.offsetByCodePoints(0, middle))
            if (metrics.stringWidth("$prefix…") <= available) lower = middle else upper = middle - 1
        }
        return text.substring(0, text.offsetByCodePoints(0, lower)) + "…"
    }

    fun font(): Font = UIManager.getFont("Label.font") ?: Font(Font.DIALOG, Font.PLAIN, 12)

    fun lines(text: String, width: Int, font: Font = font()): List<String> =
        lineCache.getOrPut(Key(text, font, width, Kind.LINES)) {
            val metrics = metrics(font)
            buildList {
                text.split('\n').forEach { paragraph ->
                    // 完整一行能放下时无需创建分词器或逐词重新测量前缀。
                    if (metrics.stringWidth(paragraph) <= width) {
                        add(paragraph.trim())
                        return@forEach
                    }
                    val breaks = BreakIterator.getLineInstance(Locale.ROOT).apply { setText(paragraph) }
                    var start = breaks.first()
                    var end = breaks.next()
                    var line = ""
                    while (end != BreakIterator.DONE) {
                        val token = paragraph.substring(start, end)
                        if (line.isNotEmpty() && metrics.stringWidth(line + token) > width) {
                            add(line.trimEnd())
                            line = ""
                        }
                        if (metrics.stringWidth(token.trimStart()) <= width) {
                            line += if (line.isEmpty()) token.trimStart() else token
                        } else {
                            // 单个标识符超过节点宽度时才按码点拆分，不拆开普通英文词。
                            token.codePoints().forEach { point ->
                                val character = String(Character.toChars(point))
                                if (line.isNotEmpty() && metrics.stringWidth(line + character) > width) {
                                    add(line.trimEnd())
                                    line = character
                                } else line += character
                            }
                        }
                        start = end
                        end = breaks.next()
                    }
                    add(line.trimEnd())
                }
            }
        }

    fun nodeSize(node: com.lessplain.model.GraphNode, question: Boolean, branch: Boolean, font: Font): Pair<Double, Double> {
        val change = node.change ?: return nodeSize(node.label, question, branch, font)
        val width = (font.size * 22).coerceIn(300, 360)
        val rows = ChangeText(node.label, change, font, width, branch)
        return width.toDouble() to rows.height.toDouble()
    }

    fun nodeSize(label: String, question: Boolean, branch: Boolean = false, font: Font = font()): Pair<Double, Double> {
        val inset = DiagramNodeGeometry.textInset(font, branch)
        return sizeCache.getOrPut(Key(label, font, inset, if (question) Kind.QUESTION else Kind.NODE)) {
            val metrics = metrics(font)
            val longest = label.split('\n').maxOfOrNull(metrics::stringWidth) ?: 0
            val width = if (question) 330 else (longest + 28 + inset).coerceIn(220, 360)
            val count = lines(label, width - 24 - inset, font).size.coerceAtLeast(1)
            width.toDouble() to (count * metrics.height + 28).coerceAtLeast(56).toDouble()
        }
    }

    fun edgeLabelSize(label: String): Pair<Double, Double> {
        val font = font()
        val text = label.take(32)
        return sizeCache.getOrPut(Key(text, font, 0, Kind.EDGE)) {
            val metrics = metrics(font)
            (metrics.stringWidth(text) + 12).toDouble() to (metrics.height + 4).toDouble()
        }
    }

    fun metrics(font: Font): java.awt.FontMetrics = fontCache.getOrPut(font) {
        val graphics = BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB).createGraphics()
        try { graphics.getFontMetrics(font) } finally { graphics.dispose() }
    }
}
