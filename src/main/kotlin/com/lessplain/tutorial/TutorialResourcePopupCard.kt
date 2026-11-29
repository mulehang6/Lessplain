package com.lessplain.tutorial

import com.intellij.openapi.ui.popup.JBPopup
import com.intellij.openapi.ui.popup.JBPopupListener
import com.intellij.openapi.ui.popup.LightweightWindowEvent
import com.intellij.openapi.ui.popup.util.PopupUtil
import com.intellij.openapi.util.Disposer
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import com.lessplain.ui.RoundedPanel
import com.lessplain.ui.nativePopupBuilder
import java.awt.BorderLayout
import java.awt.Cursor
import java.awt.event.ActionEvent
import javax.swing.AbstractAction
import javax.swing.Icon
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.KeyStroke

/** 气泡只挂载一行入口，插图与模拟都在用户打开后创建并随浮窗释放。 */
internal class TutorialResourcePopupCard<T, V>(
    private val kind: String,
    icon: Icon,
    private var resource: T,
    private var title: String,
    private val fallbackTitle: (T) -> String,
    private val summary: (T) -> String,
    private val createView: (T) -> V,
    private val refreshView: (V, T) -> Unit,
    private val content: (V) -> JComponent = { it },
    private val focus: (V) -> JComponent = { it },
    private val present: (JBPopup, JComponent) -> Unit = { popup, card -> popup.showUnderneathOf(card) },
) : RoundedPanel(), AutoCloseable where V : JComponent, V : AutoCloseable {
    private class Open<V>(val popup: JBPopup, val view: V)

    private var open: Open<V>? = null
    private var closed = false
    private val displayTitle get() = title.lineSequence().joinToString(" ").trim().ifBlank { fallbackTitle(resource) }
    private val titleLabel = JLabel("", icon, JLabel.LEADING).apply { putClientProperty("html.disable", true) }
    private val toggleLabel = JLabel()
    internal val button = JButton().apply {
        layout = BorderLayout(JBUI.scale(8), 0)
        border = JBUI.Borders.empty(4, 9)
        cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        add(titleLabel, BorderLayout.CENTER)
        add(toggleLabel, BorderLayout.EAST)
        addActionListener { toggle() }
        inputMap.put(KeyStroke.getKeyStroke("released ENTER"), "toggleResource")
        actionMap.put("toggleResource", object : AbstractAction() {
            override fun actionPerformed(event: ActionEvent) = doClick(0)
        })
    }

    init {
        add(button, BorderLayout.CENTER)
        updateLabel()
    }

    fun refresh(next: T, title: String = this.title) {
        resource = next
        this.title = title
        open?.let { refreshView(it.view, next); it.popup.setCaption(popupTitle()) }
        updateLabel()
    }

    private fun popupTitle() = "$kind · $displayTitle"

    private fun updateLabel() {
        titleLabel.text = "$displayTitle  ·  ${summary(resource)}"
        toggleLabel.text = if (open == null) "打开$kind" else "收起$kind"
        toggleLabel.foreground = UIUtil.getLabelDisabledForeground()
        button.accessibleContext.accessibleName = "${toggleLabel.text}：${titleLabel.text}"
        button.toolTipText = titleLabel.text
    }

    private fun toggle() {
        if (closed) return
        if (open != null) {
            closePopup()
            return
        }
        val view = createView(resource)
        val host = JPanel(BorderLayout()).apply {
            preferredSize = JBUI.size(560, 380)
            add(content(view), BorderLayout.CENTER)
        }
        val popup = try {
            nativePopupBuilder(host, focus(view), popupTitle(), cancelOnOutside = true)
                .setResizable(true).setLocateWithinScreenBounds(true)
                .setCancelOnWindowDeactivation(false).createPopup()
        } catch (failure: Throwable) {
            view.close()
            throw failure
        }
        val entry = Open(popup, view)
        open = entry
        PopupUtil.setPopupToggleComponent(popup, button)
        popup.addListener(object : JBPopupListener {
            override fun onClosed(event: LightweightWindowEvent) = release(entry)
        })
        Disposer.register(popup) { release(entry) }
        updateLabel()
        try { present(popup, button) } catch (failure: Throwable) { closePopup(); throw failure }
    }

    private fun release(entry: Open<V>) {
        if (open !== entry) return
        open = null
        try { entry.view.close() } finally { updateLabel() }
    }

    private fun closePopup() {
        val entry = open ?: return
        try {
            entry.popup.cancel()
            if (!entry.popup.isDisposed) Disposer.dispose(entry.popup)
        } finally {
            release(entry)
        }
    }

    override fun close() {
        closed = true
        closePopup()
    }
}
