package com.lessplain.tutorial.reading

import com.intellij.openapi.editor.ex.EditorEx
import com.intellij.openapi.editor.impl.EditorMouseHoverPopupControl
import java.awt.AWTEvent
import java.awt.Toolkit
import java.awt.event.AWTEventListener
import java.awt.event.MouseEvent
import javax.swing.JComponent
import javax.swing.SwingUtilities

/** 鼠标进入气泡时暂停底层源码悬停，离开或释放时仅归还本组件的禁用计数。 */
internal class TutorialBubbleHover(private val editor: EditorEx, private val card: JComponent) : AutoCloseable {
    private var disabled = false
    private val listener = AWTEventListener { event ->
        if (event is MouseEvent) handle(event)
    }
    private val motion = object : com.intellij.openapi.editor.event.EditorMouseMotionListener {
        override fun mouseMoved(event: com.intellij.openapi.editor.event.EditorMouseEvent) = handle(event.mouseEvent)
        override fun mouseDragged(event: com.intellij.openapi.editor.event.EditorMouseEvent) = handle(event.mouseEvent)
    }
    init {
        Toolkit.getDefaultToolkit().addAWTEventListener(listener, AWTEvent.MOUSE_EVENT_MASK or AWTEvent.MOUSE_MOTION_EVENT_MASK)
        editor.addEditorMouseMotionListener(motion)
    }
    /** IDEA 会将子组件事件转发为编辑器事件；按坐标命中，不能只认事件来源组件。 */
    internal fun handle(event: MouseEvent) {
        val child = event.component ?: return
        val local = when {
            child === editor.component || SwingUtilities.isDescendingFrom(child, editor.component) ->
                SwingUtilities.convertPoint(child, event.point, card)
            child.isShowing && card.isShowing -> event.locationOnScreen.also { SwingUtilities.convertPointFromScreen(it, card) }
            else -> null
        }
        update(card.isVisible && local?.let(card::contains) == true)
    }
    internal fun update(inside: Boolean) {
        if (inside == disabled || editor.isDisposed) return
        disabled = inside
        if (inside) EditorMouseHoverPopupControl.disablePopups(editor) else EditorMouseHoverPopupControl.enablePopups(editor)
    }
    override fun close() {
        Toolkit.getDefaultToolkit().removeAWTEventListener(listener)
        editor.removeEditorMouseMotionListener(motion)
        update(false)
    }
}
