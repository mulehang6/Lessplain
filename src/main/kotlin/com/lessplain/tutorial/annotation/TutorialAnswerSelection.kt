package com.lessplain.tutorial.annotation

import com.intellij.openapi.ui.popup.JBPopup
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.ui.awt.RelativePoint
import com.lessplain.ui.components.NativeMenuItem
import com.lessplain.ui.components.installNativeMenu
import java.awt.Point
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.SwingUtilities
import javax.swing.Timer
import javax.swing.text.JTextComponent

/** 回答的局部追问只在有选区时出现，不在笔记或空回答底部留下按钮。 */
internal class TutorialAnswerSelection(private val answer: JTextComponent, private val enabled: () -> Boolean = { true }, private val installMenu: Boolean = true, private val followUp: (String) -> Unit) : AutoCloseable {
    private var popup: JBPopup? = null
    private var dragging = false
    private val timer = Timer(140) { show() }.apply { isRepeats = false }
    private val caret = javax.swing.event.CaretListener { if (!dragging) timer.restart() }
    private val mouse = object : MouseAdapter() {
        override fun mousePressed(event: MouseEvent) { dismiss(); dragging = !SwingUtilities.isRightMouseButton(event) }
        override fun mouseReleased(event: MouseEvent) { dragging = false; if (!SwingUtilities.isRightMouseButton(event)) timer.restart() }
    }
    init {
        answer.addCaretListener(caret); answer.addMouseListener(mouse)
        if (installMenu) installNativeMenu(answer) {
            dismiss()
            listOf(NativeMenuItem("复制", !answer.selectedText.isNullOrEmpty()) { answer.copy() },
                NativeMenuItem("全选") { answer.selectAll() },
                NativeMenuItem("追问所选内容", !answer.selectedText.isNullOrEmpty()) { answer.selectedText?.let(followUp) })
        }
    }
    private fun show() {
        dismiss()
        if (!enabled()) return
        val selected = answer.selectedText?.takeIf { it.isNotEmpty() } ?: return
        if (!answer.isShowing || dragging) return
        val anchor = tutorialSelectionAnchor(answer) ?: return
        val button = com.lessplain.ui.questions.commentIconButton(com.lessplain.diagram.render.GraphControlIcon(com.lessplain.diagram.render.GraphControlIconKind.COMMENT), "追问所选内容") { dismiss(); followUp(selected) }
        popup = JBPopupFactory.getInstance().createComponentPopupBuilder(button, null).setFocusable(false).setRequestFocus(false)
            .setShowBorder(false).setShowShadow(false).setLocateByContent(true)
            .createPopup().also { it.show(RelativePoint(answer, anchor)) }
    }
    fun dismiss() { timer.stop(); popup?.cancel(); popup = null }
    override fun close() { dismiss(); answer.removeCaretListener(caret); answer.removeMouseListener(mouse); if (installMenu) answer.componentPopupMenu = null }
}

/** 使用实际文字的下沿，避免鼠标拖到行间、换行或反向选择后按钮远离选区。 */
internal fun tutorialSelectionAnchor(text: JTextComponent): Point? {
    val dot = text.caret.dot
    val offset = if (dot > text.caret.mark) dot - 1 else dot
    val bounds = text.modelToView2D(offset.coerceIn(0, text.document.length))?.bounds ?: return null
    val caret = text.modelToView2D(dot)?.bounds
    val x = if (caret?.y == bounds.y) caret.x else bounds.x + bounds.width
    val font = (text.document as? javax.swing.text.StyledDocument)?.let { it.getFont(it.getCharacterElement(offset).attributes) } ?: text.font
    val metrics = text.getFontMetrics(font)
    val selected = text.selectedText.orEmpty().replace('\n', ' ').ifEmpty { "M" }
    val inkBottom = java.awt.font.TextLayout(selected, font, metrics.fontRenderContext).bounds.maxY
    val y = bounds.y + metrics.ascent + kotlin.math.ceil(inkBottom).toInt() + com.intellij.util.ui.JBUI.scale(1)
    return Point(x.coerceIn(text.visibleRect.x, (text.visibleRect.x + text.visibleRect.width - com.intellij.util.ui.JBUI.scale(26)).coerceAtLeast(text.visibleRect.x)),
        y)
}
