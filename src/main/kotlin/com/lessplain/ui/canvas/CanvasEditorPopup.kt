package com.lessplain.ui.canvas

import com.intellij.openapi.ui.popup.JBPopup
import com.intellij.openapi.ui.popup.JBPopupListener
import com.intellij.openapi.ui.popup.LightweightWindowEvent
import com.intellij.ui.awt.RelativePoint
import com.intellij.util.ui.JBUI
import com.lessplain.core.background.BackgroundReadDispatch
import com.lessplain.ui.components.popup.clampPopupBounds
import com.lessplain.ui.components.popup.nativePopupBuilder
import com.lessplain.ui.components.popup.nativePopupLocation
import com.lessplain.ui.components.popup.setNativePopupBounds
import com.lessplain.ui.components.popup.usableScreenBoundsAt
import com.lessplain.ui.questions.SelectedCodePreview
import java.awt.Component
import java.awt.Dimension
import java.awt.Point
import java.awt.Rectangle
import javax.swing.SwingUtilities

/** 宽度按用途选择，实际高度由正文、字体和屏幕剩余空间决定。 */
internal enum class CanvasEditorStyle(val width: Int) {
    STANDARD(400), SOURCE_SELECTION(420), COMPACT_QUESTION(336),
}

/** 原生编辑弹层允许输入法窗口临时激活，并管理所有输入监听器。 */
internal class CanvasEditorPopup(
    owner: Component,
    point: Point,
    style: CanvasEditorStyle,
    title: String,
    draft: CanvasTextDraft,
    multiline: Boolean,
    save: (String) -> Unit,
    private val onClosed: () -> Unit,
    selectionPreview: SelectedCodePreview? = null,
    saveDispatch: BackgroundReadDispatch<Unit>? = null,
    onSaved: () -> Unit = {},
    anchorBounds: Rectangle? = null,
) : AutoCloseable {
    private val width = JBUI.scale(style.width)
    private val compactQuestion = style == CanvasEditorStyle.COMPACT_QUESTION
    private var initialAnchor = anchorBounds?.let { bounds ->
        Rectangle(bounds).apply { location = Point(bounds.location).also { SwingUtilities.convertPointToScreen(it, owner) } }
    }
    private var closed = false
    private var resizeQueued = false
    private val editor = CanvasTextEditor(
        title = title,
        draft = draft,
        multiline = multiline,
        save = save,
        saved = { onSaved(); close() },
        dismiss = ::close,
        cancel = { draft.retain = false; close() },
        onMetricsChanged = ::scheduleResize,
        selectionPreview = selectionPreview,
        saveDispatch = saveDispatch,
        compactQuestion = compactQuestion,
    )
    private val popup: JBPopup = try {
        nativePopupBuilder(editor, editor.input, title.takeUnless { compactQuestion }, cancelOnOutside = false) {
            !editor.composition.active
        }.setResizable(false).setLocateWithinScreenBounds(true).createPopup()
    } catch (failure: Throwable) {
        editor.close()
        throw failure
    }

    init {
        editor.preferredSize = editor.preferredSizeFor(width, Int.MAX_VALUE)
        popup.addListener(object : JBPopupListener {
            override fun onClosed(event: LightweightWindowEvent) {
                release()
            }
        })
        try {
            popup.show(RelativePoint(owner, point))
            resizeToContent()
            SwingUtilities.invokeLater {
                if (!closed && !popup.isDisposed) editor.input.requestFocusInWindow()
            }
        } catch (failure: RuntimeException) {
            close()
            throw failure
        }
    }

    override fun close() {
        if (!popup.isDisposed) popup.cancel()
        if (!popup.isDisposed) popup.dispose()
        release()
    }

    private fun scheduleResize() {
        if (closed || popup.isDisposed || !popup.isVisible || resizeQueued) return
        resizeQueued = true
        SwingUtilities.invokeLater {
            resizeQueued = false
            if (!closed && !popup.isDisposed && popup.isVisible) resizeToContent()
        }
    }

    private fun resizeToContent() {
        if (closed || popup.isDisposed || !popup.isVisible) return
        val location = nativePopupLocation(popup)
        val screen = usableScreenBoundsAt(initialAnchor?.location ?: location)
        val currentSize = popup.size
        val contentSize = editor.size.takeIf { it.width > 0 && it.height > 0 } ?: editor.preferredSize
        val popupChromeWidth = (currentSize.width - contentSize.width).coerceAtLeast(0)
        val popupChromeHeight = (currentSize.height - contentSize.height).coerceAtLeast(0)
        val screenMargin = JBUI.scale(8)
        val contentWidth = minOf(width, (screen.width - popupChromeWidth - screenMargin * 2).coerceAtLeast(1))
        val availableContentHeight = (screen.height - popupChromeHeight - screenMargin * 2).coerceAtLeast(1)

        editor.preferredSize = editor.preferredSizeFor(contentWidth, availableContentHeight)
        editor.revalidate()
        popup.content.preferredSize = null
        popup.pack(true, true)

        val bounds = initialAnchor?.let { popupNearCodeBounds(it, popup.size, screen, JBUI.scale(8)) }
            ?: clampPopupBounds(location, popup.size, screen)
        setNativePopupBounds(popup, bounds)
        initialAnchor = null // 后续输入扩展及用户拖动继续保留当前窗口位置。
    }

    private fun release() {
        if (closed) return
        closed = true
        editor.close()
        onClosed()
    }
}

/** 优先紧邻代码下方；空间不足则放上方，并限制到选区所在显示器的可用区域。 */
internal fun popupNearCodeBounds(anchor: Rectangle, size: Dimension, screen: Rectangle, gap: Int): Rectangle {
    val height = size.height.coerceIn(1, screen.height.coerceAtLeast(1))
    val below = anchor.y + anchor.height + gap
    val above = anchor.y - gap - height
    val bottom = screen.y + screen.height
    val y = when {
        below + height <= bottom -> below
        above >= screen.y -> above
        bottom - anchor.y - anchor.height >= anchor.y - screen.y -> below
        else -> above
    }
    return clampPopupBounds(Point(anchor.x, y), size, screen)
}
