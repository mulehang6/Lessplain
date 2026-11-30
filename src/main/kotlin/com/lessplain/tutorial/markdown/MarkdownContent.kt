package com.lessplain.tutorial.markdown

import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.flavours.gfm.GFMFlavourDescriptor
import org.intellij.plugins.markdown.lang.parser.MarkdownParserManager

/** 可见文字的每个 UTF-16 单元保留其 Markdown 偏移，样式不参与选区计数。 */
internal data class MappedText(val text: String, val offsets: List<Int>, val styles: List<TextStyle> = emptyList()) {
    fun source(index: Int): Int = offsets[index.coerceIn(0, offsets.lastIndex)]
}

internal data class TextStyle(val start: Int, val end: Int, val kind: String, val href: String? = null)
internal data class MarkdownContent(
    val start: Int,
    val end: Int,
    val kind: String,
    val text: MappedText,
    val language: String = "",
    val resourceId: String = "",
    val sourceId: String? = null,
    val resourceTitle: String = "",
)

/** 使用平台 GFM 解析器确定块边界，再生成保留源范围的有限预览模型。 */
internal fun parseMarkdown(markdown: String): List<MarkdownContent> {
    if (markdown.isEmpty()) return emptyList()
    val root = MarkdownParserManager.parseContent(markdown, GFMFlavourDescriptor())
    return root.children.filter { it.endOffset > it.startOffset && markdown.substring(it.startOffset, it.endOffset).isNotBlank() }.flatMap { node ->
        val start = node.startOffset
        val raw = markdown.substring(start, node.endOffset)
        val end = node.endOffset
        val code = node.type == MarkdownElementTypes.CODE_FENCE || node.type == MarkdownElementTypes.CODE_BLOCK
        val references = if (code) emptyList()
            else resourceReferences(raw, start)
        val resource = references.singleOrNull()?.takeIf { image ->
            markdown.substring(start, image.start).isBlank() && markdown.substring(image.end, end).isBlank()
        }
        when {
            !code && raw.trimStart().startsWith("<!-- lessplain:step") ->
                listOf(MarkdownContent(start, end, "step", mappedPlain(raw, start)))
            resource != null -> listOf(MarkdownContent(start, end, resource.kind, mappedPlain(raw, start),
                resourceId = resource.id, resourceTitle = resource.title))
            code -> listOf(markdownCode(raw, start, end, node.type == MarkdownElementTypes.CODE_FENCE))
            node.type.toString().contains("TABLE") && references.isEmpty() -> listOf(MarkdownContent(start, end, "table", mappedPlain(raw, start)))
            else -> {
                val prefix = Regex("^(#{1,6})\\s+").find(raw)
                val contentStart = prefix?.value?.length ?: 0
                val kind = if (prefix != null) "heading${prefix.groupValues[1].length}" else "text"
                buildList {
                    var cursor = contentStart
                    fun textUntil(to: Int) {
                        if (to > cursor && raw.substring(cursor, to).isNotBlank())
                            add(MarkdownContent(start + cursor, start + to, kind, inlineMarkdown(raw.substring(cursor, to), start + cursor)))
                    }
                    references.forEach { image ->
                        textUntil(image.start - start)
                        add(MarkdownContent(image.start, image.end,
                            image.kind, mappedPlain(markdown.substring(image.start, image.end), image.start),
                            resourceId = image.id, resourceTitle = image.title))
                        cursor = image.end - start
                    }
                    textUntil(raw.length)
                }
            }
        }
    }
}

internal fun mappedPlain(text: String, offset: Int) = MappedText(text, (0..text.length).map { offset + it })

internal fun inlineMarkdown(raw: String, sourceStart: Int): MappedText {
    val text = StringBuilder()
    val offsets = mutableListOf<Int>()
    val styles = mutableListOf<TextStyle>()
    fun append(value: String, start: Int, style: String? = null, href: String? = null) {
        val begin = text.length
        text.append(value)
        offsets += value.indices.map { sourceStart + start + it }
        if (style != null) styles += TextStyle(begin, text.length, style, href)
    }
    val pattern = Regex("\\[([^]\\n]+)]\\(([^)]+)\\)|`([^`\\n]+)`|\\*\\*([^*]+)\\*\\*|__([^_]+)__|\\*([^*\\n]+)\\*")
    var cursor = 0
    pattern.findAll(raw).forEach { match ->
        append(raw.substring(cursor, match.range.first), cursor)
        val group = listOf(1, 3, 4, 5, 6).first { match.groups[it] != null }
        val value = requireNotNull(match.groups[group])
        append(value.value, value.range.first, when (group) { 1 -> "link"; 3 -> "code"; 6 -> "emphasis"; else -> "strong" }, if (group == 1) match.groupValues[2] else null)
        cursor = match.range.last + 1
    }
    append(raw.substring(cursor), cursor)
    offsets += sourceStart + raw.length
    return MappedText(text.toString(), offsets, styles)
}
