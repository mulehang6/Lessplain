package com.lessplain.tutorial.reading

import com.lessplain.tutorial.markdown.occurrences

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.editor.Document
import com.intellij.openapi.editor.RangeMarker
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.vfs.LocalFileSystem
import com.lessplain.ide.source.sourceExcerptChanged
import com.lessplain.model.SourceAnchor
import com.lessplain.storage.sha256
import com.lessplain.tutorial.TutorialProblem
import com.lessplain.tutorial.TutorialSource
import com.lessplain.tutorial.persistence.TutorialStore
import com.lessplain.tutorial.persistence.newId
import com.lessplain.tutorial.tutorialRequire
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap

internal const val TUTORIAL_STALE_SOURCE_MESSAGE = "原关注范围已变化或不唯一；材料和批注仍保留"

/** 只负责精确定位和编辑跟踪，不安装 highlighter、hover 或 gutter。 */
internal class TutorialSources(private val project: Project, private val store: TutorialStore) : AutoCloseable {
    private val markers = ConcurrentHashMap<String, RangeMarker>()

    fun resolve(path: String, context: String, focus: String): TutorialSource {
        val focuses = occurrences(context, focus)
        tutorialRequire(focus.isNotEmpty() && focuses.size == 1, "AMBIGUOUS_FOCUS", "focus", "关注文本必须在上下文内唯一出现，请收窄上下文")
        return capture(path, context, focuses.single(), focuses.single() + focus.length)
    }

    /** IDE 选区已给出准确范围，同一上下文内重复词也能明确区分；Agent 接口不接受这些偏移。 */
    fun capture(path: String, context: String, start: Int, end: Int): TutorialSource = ApplicationManager.getApplication().runReadAction<TutorialSource> {
        val file = file(path) ?: throw TutorialProblem("SOURCE_NOT_FOUND", "path", "项目内文件不存在")
        val document = FileDocumentManager.getInstance().getDocument(file) ?: throw TutorialProblem("SOURCE_NOT_FOUND", "path", "无法读取源码文档")
        val matches = occurrences(document.text, context)
        tutorialRequire(context.isNotBlank() && matches.size == 1, if (matches.isEmpty()) "TEXT_NOT_FOUND" else "AMBIGUOUS_SOURCE", "context",
            "定位上下文需唯一匹配，候选行：${matches.map { document.getLineNumber(it) + 1 }}")
        tutorialRequire(start >= 0 && end > start && end <= context.length, "INVALID_RANGE", "focus", "选区超出定位上下文")
        val source = store.saveSource(TutorialSource(newId("src"), path.replace('\\', '/'), context, context.substring(start, end), start, end, sha256(document.text)))
        range(source, document, track = true)
        source
    }

    fun anchor(id: String): SourceAnchor {
        val source = store.source(id)
        return SourceAnchor(source.path, null, source.context, source.version, focusStart = source.start, focusEnd = source.end)
    }

    /** 保存已冻结的源码和精确关注范围，原文件变化后仍可读回。 */
    fun registerFrozen(anchor: SourceAnchor): TutorialSource = store.saveSource(
        TutorialSource(newId("src"), anchor.path, anchor.text, anchor.focusedText,
            anchor.focusStart ?: 0, anchor.focusEnd ?: anchor.text.length, anchor.version),
    )

    /** 调用者在后台检查当前文档，沿用阅读位置，但不新建跟随标记。 */
    internal fun staleSourceIds(sources: Collection<TutorialSource>): Set<String> {
        if (sources.isEmpty()) return emptySet()
        return ApplicationManager.getApplication().runReadAction<Set<String>> {
            val documents = mutableMapOf<String, Document?>()
            sources.filter { source ->
                ProgressManager.checkCanceled()
                if (source.path !in documents) {
                    documents[source.path] = file(source.path)?.let(FileDocumentManager.getInstance()::getDocument)
                }
                documents[source.path]?.let { range(source, it, track = false) } == null
            }.mapTo(mutableSetOf()) { it.id }
        }
    }

    private fun range(source: TutorialSource, document: Document, track: Boolean): TextRange? {
        markers[source.id]?.let { marker ->
            if (!marker.isValid || sourceExcerptChanged(document.charsSequence, marker.startOffset, marker.endOffset, source.focus)) return null
            return TextRange(marker.startOffset, marker.endOffset)
        }
        val matches = occurrences(document.text, source.context)
        if (matches.size != 1) return null
        val offset = matches.single()
        if (source.start < 0 || source.end > source.context.length || source.context.substring(source.start, source.end) != source.focus) return null
        val range = TextRange(offset + source.start, offset + source.end)
        if (track) markers[source.id] = document.createRangeMarker(range.startOffset, range.endOffset)
        return range
    }

    fun reveal(id: String) {
        val located = locate(id)
        val editor = FileEditorManager.getInstance(project).openTextEditor(OpenFileDescriptor(project, located.first, located.second.first), true)
            ?: throw TutorialProblem("SOURCE_NOT_FOUND", "id", "无法打开源码编辑器")
        editor.selectionModel.setSelection(located.second.first, located.second.last + 1)
        editor.caretModel.moveToOffset(located.second.last + 1)
        editor.scrollingModel.scrollToCaret(com.intellij.openapi.editor.ScrollType.MAKE_VISIBLE)
    }

    /** 讲解联动只打开文档并返回准确范围，不改变光标、选区或键盘焦点。 */
    fun follow(id: String): Pair<com.intellij.openapi.editor.Editor, IntRange> {
        val located = locate(id)
        val manager = FileEditorManager.getInstance(project)
        val selected = manager.selectedTextEditor?.takeIf { FileDocumentManager.getInstance().getFile(it.document) == located.first }
        val existing = manager.getEditors(located.first).filterIsInstance<com.intellij.openapi.fileEditor.TextEditor>().firstOrNull()?.editor
        val carets = existing?.caretModel?.caretsAndSelections
        val editor = selected ?: manager.openFile(located.first, false)
            .filterIsInstance<com.intellij.openapi.fileEditor.TextEditor>().firstOrNull()?.editor
            ?: throw TutorialProblem("SOURCE_NOT_FOUND", "id", "无法打开源码编辑器")
        if (selected == null && carets != null && existing === editor) editor.caretModel.caretsAndSelections = carets
        return editor to located.second
    }

    private fun locate(id: String): Pair<com.intellij.openapi.vfs.VirtualFile, IntRange> {
        val source = store.source(id)
        return ApplicationManager.getApplication().runReadAction<Pair<com.intellij.openapi.vfs.VirtualFile, IntRange>?> {
            val file = file(source.path) ?: return@runReadAction null
            val document = FileDocumentManager.getInstance().getDocument(file) ?: return@runReadAction null
            val range = range(source, document, track = true) ?: return@runReadAction null
            file to (range.startOffset until range.endOffset)
        } ?: throw TutorialProblem("SOURCE_STALE", "id", TUTORIAL_STALE_SOURCE_MESSAGE)
    }

    private fun file(path: String): com.intellij.openapi.vfs.VirtualFile? {
        val base = project.basePath ?: return null
        val root = Path.of(base).toAbsolutePath().normalize()
        val target = root.resolve(path).normalize()
        if (!target.startsWith(root)) return null
        val realTarget = try { target.toRealPath().takeIf { it.startsWith(root.toRealPath()) } }
            catch (_: java.io.IOException) { null } ?: return null
        return LocalFileSystem.getInstance().findFileByNioFile(realTarget)
    }

    override fun close() { markers.values.forEach(RangeMarker::dispose); markers.clear() }
}
