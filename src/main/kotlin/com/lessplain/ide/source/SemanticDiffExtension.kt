package com.lessplain.ide.source

import com.intellij.diff.DiffContentFactory
import com.intellij.diff.DiffContext
import com.intellij.diff.DiffExtension
import com.intellij.diff.DiffManager
import com.intellij.diff.FrameDiffTool
import com.intellij.diff.requests.DiffRequest
import com.intellij.diff.requests.SimpleDiffRequest
import com.intellij.diff.tools.fragmented.UnifiedDiffViewer
import com.intellij.diff.tools.util.base.DiffViewerBase
import com.intellij.diff.tools.util.base.DiffViewerListener
import com.intellij.diff.tools.util.side.TwosideTextDiffViewer
import com.intellij.diff.util.DiffUserDataKeys
import com.intellij.diff.util.Side
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.fileTypes.FileTypeManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Key
import com.intellij.openapi.util.Pair
import com.lessplain.core.background.cancellationAwareResult
import com.lessplain.explore.changes.ComparisonFocus
import com.lessplain.explore.changes.ComparisonSources
import com.lessplain.explore.changes.DiffLocation
import com.lessplain.explore.changes.Snapshot
import com.lessplain.explore.changes.focus
import com.lessplain.ide.UnderstandingService
import com.lessplain.ide.inlay.DetailReading
import com.lessplain.ide.inlay.EditorSourceInsightMarker
import com.lessplain.ide.inlay.SourceInlayNavigation
import com.lessplain.ide.source.anchor.captureSourceFocus
import com.lessplain.ide.source.question.SourceNodeBinding
import com.lessplain.model.GraphBasis
import com.lessplain.model.SourceAnchor

private val SESSION = Key.create<DiffSession>("lessplain.comparison")
internal val DIFF_SELECTION = Key.create<() -> SourceAnchor?>("lessplain.comparison.selection")

/** 只监听带本次讲解标记的请求。切换统一和并排模式会为同一请求重新创建 viewer。 */
class SemanticDiffExtension : DiffExtension() {
    override fun onViewerCreated(viewer: FrameDiffTool.DiffViewer, context: DiffContext, request: DiffRequest) {
        val session = request.getUserData(SESSION) ?: return
        if (viewer is UnifiedDiffViewer || viewer is TwosideTextDiffViewer) {
            session.bind(viewer as DiffViewerBase)
        }
    }
}

internal data class SourceHint(
    val anchor: SourceAnchor,
    val label: String,
    val navigation: SourceInlayNavigation,
    val binding: SourceNodeBinding,
    val reading: DetailReading?,
)

/** 一个项目只保留一个活动讲解，同文件翻步复用可见的原生 Diff。 */
internal class SemanticDiffNavigation(private val service: UnderstandingService) {
    private val project get() = service.project
    private var session: DiffSession? = null
    private var pending: AutoCloseable? = null

    fun clear() {
        pending?.close()
        pending = null
        session?.clear()
    }

    fun request(
        basis: GraphBasis, hint: SourceHint, navigate: Boolean,
        valid: () -> Boolean, completed: (Result<String?>) -> Unit,
    ) {
        clear()
        val snapshot = session?.file?.takeIf {
            it.versions.base == basis.base && it.versions.head == basis.head &&
                it.path == hint.anchor.path.replace('\\', '/')
        }
        if (!navigate && snapshot == null) return
        pending = service.readBackground({
            if (snapshot != null) snapshot.focus(hint.anchor)
            else ComparisonSources(project, basis).focus(hint.anchor)
        }) { result ->
            pending = null
            if (valid()) completed(cancellationAwareResult {
                show(result.getOrThrow(), hint, navigate)
                null
            })
        }
    }

    private fun show(focus: ComparisonFocus, hint: SourceHint, navigate: Boolean) {
        val current = session
        if (current != null && current.accepts(focus.file)) {
            current.update(focus.location, hint, navigate)
        } else if (navigate) {
            val next = DiffSession(focus.file)
            session = next
            next.update(focus.location, hint, true)
            DiffManager.getInstance().showDiff(project, next.request(project))
        }
    }
}

private val DiffLocation.side get() = if (oldSide) Side.LEFT else Side.RIGHT

internal class DiffSession(val file: Snapshot) {
    private var viewer: DiffViewerBase? = null
    private var marker: EditorSourceInsightMarker? = null
    private var editor: Editor? = null
    private var hint: SourceHint? = null
    private lateinit var location: DiffLocation
    private var ready = false
    private var scroll = false
    private var focus: DiffViewportFocus? = null

    fun accepts(other: Snapshot) = file.path == other.path && file.versions == other.versions &&
        viewer?.component?.isShowing == true

    /** 始终展示固定版本的完整只读文档，新增和删除文件的另一侧为空。 */
    fun request(project: Project): SimpleDiffRequest {
        val type = FileTypeManager.getInstance().getFileTypeByFileName(file.path)
        val factory = DiffContentFactory.getInstance()
        return SimpleDiffRequest(
            "${file.path} · ${file.versions.label}",
            factory.create(project, file.before, type),
            factory.create(project, file.after, type),
            file.versions.base, file.versions.head,
        ).apply {
            putUserData(DiffUserDataKeys.FORCE_READ_ONLY, true)
            putUserData(SESSION, this@DiffSession)
            putUserData(DiffUserDataKeys.SCROLL_TO_LINE, Pair.create(location.side, location.lines.first - 1))
            putUserData(DiffUserDataKeys.PREFERRED_FOCUS_SIDE, location.side)
        }
    }

    fun update(position: DiffLocation, value: SourceHint, navigate: Boolean) {
        location = position
        hint = value
        scroll = navigate
        install()
    }

    fun bind(active: DiffViewerBase) {
        detach()
        ready = false
        viewer = active
        if (hint != null) scroll = true
        active.addListener(object : DiffViewerListener() {
            override fun onBeforeRediff() {
                if (viewer !== active) return
                ready = false
                detach()
            }

            override fun onAfterRediff() {
                if (viewer !== active) return
                ready = true
                install()
            }

            override fun onDispose() {
                if (viewer !== active) return
                detach()
                viewer = null
                ready = false
            }
        })
    }

    private fun install() {
        val value = hint ?: return
        val active = viewer ?: return
        if (!ready || active.isDisposed) return
        detach()
        val side = location.side
        val target = when (active) {
            is UnifiedDiffViewer -> active.editor
            is TwosideTextDiffViewer -> active.getEditor(side)
            else -> return
        }
        val document = target.document
        fun displayLine(line: Int) = if (active is UnifiedDiffViewer) active.transferLineToOnesideStrict(side, line) else line
        val ranges = diffFocusRanges(value.anchor.focusedText, location, ::displayLine) { line ->
            if (line in 0 until document.lineCount) document.getLineStartOffset(line) else null
        }
        val first = ranges.firstOrNull() ?: return
        val start = first.first
        val text = value.anchor.focusedText
        var index = 0
        for (range in ranges) {
            val end = index + range.last - range.first + 1
            if (sourceExcerptChanged(document.charsSequence, range.first, range.last + 1, text.substring(index, end))) return
            index = end
        }
        editor = target
        val installed = EditorSourceInsightMarker(target, start, first.last + 1, value.label, value.navigation,
            value.binding, value.reading, ranges.drop(1))
        marker = installed
        target.putUserData(DIFF_SELECTION) { captureSelection(active, target, side) }
        if (scroll) {
            if (active is TwosideTextDiffViewer) active.scrollToLine(side, location.lines.first - 1)
            target.selectionModel.removeSelection()
            target.caretModel.moveToOffset(start)
            focus = DiffViewportFocus(target, start, installed::navigationBounds) {
                scroll = false
                focus = null
            }
        }
    }

    /** 将选区还原成固定版本的源码，拒绝跨两侧拼接的选区。 */
    private fun captureSelection(active: DiffViewerBase, target: Editor, side: Side): SourceAnchor? {
        val selection = target.selectionModel
        val selected = selection.selectedText?.takeIf { it.isNotBlank() } ?: return null
        val document = target.document
        val line = document.getLineNumber(selection.selectionStart)
        val sourceLine = if (active is UnifiedDiffViewer) active.transferLineFromOnesideStrict(side, line) else line
        if (sourceLine < 0) return null
        if (active is UnifiedDiffViewer) {
            val last = document.getLineNumber(selection.selectionEnd - 1)
            if ((line..last).any { active.transferLineFromOnesideStrict(side, it) != sourceLine + it - line }) return null
        }
        val original = (active.request.contents[side.index] as com.intellij.diff.contents.DocumentContent).document
        if (sourceLine >= original.lineCount) return null
        val start = original.getLineStartOffset(sourceLine) + selection.selectionStart - document.getLineStartOffset(line)
        val end = start + selected.length
        if (sourceExcerptChanged(original.charsSequence, start, end, selected)) return null
        val focus = captureSourceFocus(original.text, file.path, start, end)
        return focus.anchor.copy(focusStart = focus.start, focusEnd = focus.end)
    }

    private fun detach() {
        focus?.close()
        focus = null
        editor?.putUserData(DIFF_SELECTION, null)
        editor = null
        marker?.dispose()
        marker = null
    }

    fun clear() {
        hint = null
        detach()
    }
}

/** 统一查看时另一侧的改动会打断连续焦点。沿源侧逐行映射，断点处拆开高亮。 */
internal fun diffFocusRanges(
    text: String, location: DiffLocation, displayLine: (Int) -> Int, lineStart: (Int) -> Int?,
): List<IntRange> {
    var line = location.lines.first - 1
    var previous = displayLine(line)
    var start = (lineStart(previous) ?: return emptyList()) + location.column
    val ranges = mutableListOf<IntRange>()
    var from = 0
    for (index in text.indices) {
        if (text[index] != '\n' || index == text.lastIndex) continue
        val next = displayLine(++line)
        if (next != previous + 1) {
            ranges += start until (start + index + 1 - from)
            from = index + 1
            start = lineStart(next) ?: return emptyList()
        }
        previous = next
    }
    ranges += start until (start + text.length - from)
    return ranges
}
