package com.lessplain.ide.source

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.ScrollType
import com.intellij.openapi.editor.event.VisibleAreaEvent
import com.intellij.openapi.editor.event.VisibleAreaListener
import com.intellij.openapi.editor.ex.util.EditorUtil
import java.awt.Rectangle

/**
 * 原生 Diff 会在首次布局时恢复滚动位置。等视口有尺寸、布局事件和原生滚动结束后，
 * 一次性校准源码与讲解的位置。切换节点或重新计算差异时撤销旧请求。
 */
internal class DiffViewportFocus(
    private val editor: Editor,
    private val offset: Int,
    private val hintBounds: () -> Rectangle?,
    private val completed: () -> Unit,
) : VisibleAreaListener, AutoCloseable {
    private val model = editor.scrollingModel
    private var closed = false
    private var queued = false

    init {
        model.addVisibleAreaListener(this)
        schedule()
    }

    override fun visibleAreaChanged(e: VisibleAreaEvent) = schedule()

    private fun schedule() {
        if (closed || queued || editor.isDisposed || model.visibleArea.isEmpty) return
        queued = true
        ApplicationManager.getApplication().invokeLater({
            if (!closed && !editor.isDisposed) model.runActionOnScrollingFinished(::reveal)
        }, ModalityState.current())
    }

    private fun reveal() {
        if (closed || editor.isDisposed) return
        queued = false
        if (model.visibleArea.isEmpty) return
        close()
        EditorUtil.runWithAnimationDisabled(editor) {
            editor.caretModel.moveToOffset(offset)
            model.scrollToCaret(ScrollType.CENTER)
            hintBounds()?.let(::fitHint)
        }
        completed()
    }

    private fun fitHint(hint: Rectangle) {
        val line = editor.offsetToXY(offset).y
        val area = model.visibleArea
        val top = minOf(line, hint.y)
        val bottom = maxOf(line + editor.lineHeight, hint.y + hint.height)
        if (top >= area.y && bottom <= area.y + area.height) return
        // 气泡比视口还高时优先保留焦点行，并尽可能显示气泡开头。
        val center = top + (bottom - top - area.height) / 2
        val y = center.coerceIn(line - (area.height - editor.lineHeight).coerceAtLeast(0), line)
        model.scrollVertically(y.coerceAtLeast(0))
    }

    override fun close() {
        if (closed) return
        closed = true
        model.removeVisibleAreaListener(this)
    }
}
