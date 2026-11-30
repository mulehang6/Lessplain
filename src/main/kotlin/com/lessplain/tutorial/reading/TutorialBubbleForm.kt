package com.lessplain.tutorial.reading

import com.lessplain.tutorial.markdown.TutorialStep

import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.util.TextRange
import com.intellij.util.ui.JBUI
import com.lessplain.tutorial.TutorialAnnotation
import com.lessplain.tutorial.tutorialRequire
import java.awt.BorderLayout
import javax.swing.JPanel
import javax.swing.JTextArea

/** 气泡内只有一个输入会话：编辑当前 Markdown，或填写一条追问，均不另开窗口。 */
internal class TutorialBubbleForm(private val view: TutorialStepHost, private val changed: () -> Unit) : AutoCloseable {
    val input = JTextArea().apply { lineWrap = true; wrapStyleWord = true; margin = JBUI.insets(8) }
    val panel = JPanel(BorderLayout(0, JBUI.scale(6))).apply { isOpaque = false; isVisible = false }
    private val composition = com.lessplain.ui.canvas.EditorComposition()
    private val status = javax.swing.JLabel()
    val submit = com.lessplain.ui.questions.commentIconButton(com.lessplain.diagram.render.GraphControlIcon(com.lessplain.diagram.render.GraphControlIconKind.COPIED), "保存") { requestCommit(true) }
    private val queue = javax.swing.JButton("加入待发清单").apply { addActionListener { requestCommit(false) } }
    internal val cancel = com.lessplain.ui.questions.commentIconButton(com.lessplain.diagram.render.GraphControlIcon(com.lessplain.diagram.render.GraphControlIconKind.CANCEL_ROUTE), "取消") { dismiss() }
    private var edit: TutorialStep? = null
    private var marker: com.intellij.openapi.editor.RangeMarker? = null
    private var original = ""
    private var question: TutorialAnnotation? = null
    private var updating = false
    private var closed = false
    val editing get() = edit != null

    init {
        panel.add(com.lessplain.ui.questions.CommentInputPane(input).apply { preferredSize = JBUI.size(100, 120) }, BorderLayout.CENTER)
        panel.add(JPanel(BorderLayout()).apply {
            isOpaque = false; add(status, BorderLayout.CENTER)
            add(JPanel(java.awt.FlowLayout(java.awt.FlowLayout.RIGHT, 0, 0)).apply { isOpaque = false; add(cancel); add(queue); add(submit) }, BorderLayout.EAST)
        }, BorderLayout.SOUTH)
        panel.preferredSize = JBUI.size(100, 158)
        input.addInputMethodListener(object : java.awt.event.InputMethodListener {
            override fun inputMethodTextChanged(event: java.awt.event.InputMethodEvent) {
                composition.changed(event.text?.let { it.endIndex - it.beginIndex } ?: 0, event.committedCharacterCount)
            }
            override fun caretPositionChanged(event: java.awt.event.InputMethodEvent) = Unit
        })
        input.document.addDocumentListener(object : javax.swing.event.DocumentListener {
            override fun insertUpdate(e: javax.swing.event.DocumentEvent) = saveDraft()
            override fun removeUpdate(e: javax.swing.event.DocumentEvent) = saveDraft()
            override fun changedUpdate(e: javax.swing.event.DocumentEvent) = saveDraft()
        })
    }

    fun edit(point: TutorialStep) {
        if (panel.isVisible) { input.requestFocusInWindow(); return }
        edit = point
        val doc = view.document
        marker = doc.createRangeMarker(point.start, point.end)
        original = point.answerId?.let { view.service.store.annotation(it).answer } ?: doc.getText(TextRange(point.start, point.end))
        begin(original, "保存讲解")
    }

    fun ask(draft: TutorialAnnotation) {
        if (panel.isVisible) { input.requestFocusInWindow(); return }
        question = view.service.store.annotations(view.id).firstOrNull {
            it.status == "draft" && it.kind == "question" && it.stepId == draft.stepId && it.parentId == draft.parentId && it.quote == draft.quote
        } ?: draft
        begin(question!!.text, "提交并复制问题")
    }

    private fun begin(text: String, action: String) {
        updating = true
        try { input.text = text } finally { updating = false }
        input.isEditable = true; status.text = ""; submit.toolTipText = action; submit.isEnabled = true
        queue.isVisible = question != null; queue.isEnabled = true
        panel.isVisible = true; changed(); input.requestFocusInWindow()
    }

    private fun saveDraft() {
        if (updating || closed) return
        question?.takeIf { it.status == "draft" }?.let { draft -> view.service.attempt {
            view.service.store.saveAnnotationDraft(draft, input.text, allowCreate = true)
        } }
    }

    private fun requestCommit(copy: Boolean) {
        input.inputContext?.endComposition()
        javax.swing.SwingUtilities.invokeLater { if (!closed && !composition.active) view.service.attempt { commit(copy) } }
    }

    internal fun commit(copy: Boolean = true) {
        val point = edit
        if (point != null) {
            val doc = view.document
            if (point.answerId != null) {
                val answer = view.service.store.annotation(point.answerId)
                tutorialRequire(answer.answer == original, "CONFLICT", "answer", "回答已变化，请重新编辑")
                view.service.answer(answer.id, input.text, answer.answerMaterialId)
            } else {
                val range = requireNotNull(marker)
                tutorialRequire(range.isValid && doc.getText(TextRange(range.startOffset, range.endOffset)) == original,
                    "CONFLICT", "markdown", "讲解已变化，请重新编辑")
                WriteCommandAction.runWriteCommandAction(view.service.project, "编辑讲解", null, Runnable {
                    doc.replaceString(range.startOffset, range.endOffset, "\n\n${input.text.trim()}\n\n")
                })
            }
            dismiss(); view.refreshSteps()
        } else question?.let { draft ->
            tutorialRequire(input.text.isNotBlank(), "EMPTY_QUESTION", "text", "请输入问题")
            saveDraft()
            question = view.service.submitQuestion(draft.id, copyToClipboard = copy)
            input.isEditable = false; submit.isEnabled = false; queue.isEnabled = false
            status.text = if (copy) "已提交并复制，等待回答" else "已加入待发清单"
        }
    }

    fun dismiss() {
        marker?.dispose(); marker = null; edit = null; question = null
        panel.isVisible = false; changed()
    }
    override fun close() { closed = true; marker?.dispose(); marker = null }
}
