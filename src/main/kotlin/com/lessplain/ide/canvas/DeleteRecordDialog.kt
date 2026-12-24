package com.lessplain.ide.canvas

import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.text.StringUtil
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import com.lessplain.ui.components.UnderstandingUiMetrics
import com.lessplain.ui.components.list.DeleteRecordState
import java.awt.BorderLayout
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.JTextArea

/** 使用 IDE 对话框外观与动作，取消为初始焦点和默认动作。 */
internal class DeleteRecordDialog(
    project: Project,
    private val state: DeleteRecordState,
    private val confirm: () -> Unit,
    private val cancel: () -> Unit,
    closed: () -> Unit,
) : DialogWrapper(project), DeleteRecordWindow {
    init {
        title = "删除${state.kind}"
        setOKButtonText("删除")
        setCancelButtonText("取消")
        okAction.putValue(DEFAULT_ACTION, null)
        cancelAction.putValue(DEFAULT_ACTION, true)
        cancelAction.putValue(FOCUSED_ACTION, true)
        init()
        Disposer.register(disposable) { closed() }
    }

    override fun createCenterPanel(): JComponent = JPanel(BorderLayout(0, JBUI.scale(UnderstandingUiMetrics.SECTION_GAP))).apply {
        border = JBUI.Borders.empty(UnderstandingUiMetrics.SMALL_GAP, 0)
        add(JTextArea(state.title).apply {
            isEditable = false
            isFocusable = false
            isOpaque = false
            lineWrap = true
            wrapStyleWord = true
            columns = 42
            rows = 2
            font = JBFont.regular()
            accessibleContext.accessibleName = "将删除的${state.kind}"
        }, BorderLayout.CENTER)
        add(JBLabel(state.description), BorderLayout.SOUTH)
    }

    override fun doOKAction() {
        if (isDisposed || state.busy) return
        setErrorText(null)
        confirm()
        if (!isDisposed) setErrorText(state.error?.let(StringUtil::escapeXmlEntities))
    }

    override fun doCancelAction() {
        cancel()
        if (!isDisposed) super.doCancelAction()
    }

    override fun close() {
        if (!isDisposed) close(CANCEL_EXIT_CODE)
    }
}
