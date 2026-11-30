package com.lessplain.tutorial.editor

import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.editor.event.DocumentEvent
import com.intellij.openapi.editor.event.DocumentListener
import com.intellij.openapi.editor.event.EditorMouseEvent
import com.intellij.openapi.editor.event.EditorMouseListener
import com.intellij.openapi.editor.event.EditorMouseMotionListener
import com.intellij.openapi.editor.event.SelectionEvent
import com.intellij.openapi.editor.event.SelectionListener
import com.intellij.openapi.editor.event.VisibleAreaEvent
import com.intellij.openapi.editor.event.VisibleAreaListener
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.ui.OnePixelSplitter
import com.lessplain.ide.uiRead
import com.lessplain.tutorial.TutorialAnnotation
import com.lessplain.tutorial.TutorialDisplayMode
import com.lessplain.tutorial.TutorialReadingState
import com.lessplain.tutorial.TutorialService
import com.lessplain.tutorial.annotation.TutorialAnnotationMarks
import com.lessplain.tutorial.annotation.TutorialAnnotationWindows
import com.lessplain.tutorial.annotation.TutorialAnswerSelection
import com.lessplain.tutorial.annotation.TutorialSelectionActions
import com.lessplain.tutorial.annotation.tutorialActionsKey
import com.lessplain.tutorial.markdown.sourceIds
import com.lessplain.tutorial.markdown.TutorialStep
import com.lessplain.tutorial.reading.TutorialStepHost
import com.lessplain.tutorial.reading.TutorialStepReader
import com.lessplain.ui.components.NativeMenuItem
import com.lessplain.ui.components.installNativeMenu
import java.awt.BorderLayout
import java.awt.Point
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.event.MouseMotionAdapter
import javax.swing.JPanel
import javax.swing.SwingUtilities
import javax.swing.Timer

/** 编辑与只读预览明确分离，模式切换不替换规范 Document 或输入状态。 */
internal class TutorialEditorView(
    private val project: Project,
    override val id: String,
    private val panel: Boolean = false,
    reading: TutorialReadingState? = null,
    back: TutorialBack? = null,
    guided: Boolean = false,
) : JPanel(BorderLayout()), AutoCloseable, TutorialStepHost, com.intellij.openapi.editor.colors.EditorColorsListener {
    override val service = project.getService(TutorialService::class.java)
    val editor = EditorFactory.getInstance().createEditor(service.document(id), project)
    override val document get() = editor.document
    val preview = TutorialPreviewPane(document, service, id, editor)
    val previewScroll = TutorialPreviewScrollPane(preview, editor)
    private val lifetime = Disposer.newDisposable("Lessplain tutorial editor")
    private val floating = TutorialAnnotationWindows(project, id, service, this)
    val actions = TutorialSelectionActions(service, id, floating)
    private val marks = TutorialAnnotationMarks(editor, service, id)
    private val body = JPanel(BorderLayout())
    val split = OnePixelSplitter(false, 0.5f).apply { setHonorComponentsMinimumSize(false) }
    val tabActions = TutorialLayoutActions(this)
    internal val backButton = back?.let { com.lessplain.ui.components.compactIconButton(com.intellij.icons.AllIcons.Actions.Back, it.label, it.action) }
    private val initialReading = reading ?: service.store.reading(id, panel)
    private var divider = initialReading.divider
    var mode = if (guided) TutorialDisplayMode.STEPS else initialReading.mode.takeUnless { it == TutorialDisplayMode.STEPS } ?: TutorialDisplayMode.PREVIEW
        private set
    override val stepMode get() = mode == TutorialDisplayMode.STEPS
    override val steps = TutorialStepReader(this, initialReading)
    override var onStepSelected: ((String) -> Unit)? = null
    internal var detailAnswerId: String? = null
        private set
    private val displayingAnswer get() = detailAnswerId != null || mode == TutorialDisplayMode.STEPS && steps.answer != null
    private val answerSelection = TutorialAnswerSelection(preview, { displayingAnswer }) { askFromTutorial() }
    val focusTarget get() = if (mode == TutorialDisplayMode.EDIT) editor.contentComponent else preview
    private var registration: AutoCloseable? = null
    private var closed = false
    private var syncing = false
    private var refreshing = false
    private var readingToRestore: TutorialReadingState? = initialReading
    private var displayGeneration = 0
    private val timer = Timer(120) { com.intellij.openapi.application.ApplicationManager.getApplication().invokeLater { if (!closed) uiRead { refresh() } } }.apply { isRepeats = false }
    private val fonts = com.lessplain.ui.components.CanvasUiFonts(emptyList()) { timer.restart() }
    private val subscription = service.onChanged { changed -> if (changed == id && !closed) timer.restart() }

    init {
        if (!panel) tabActions.add(object : com.intellij.openapi.project.DumbAwareAction("移回插件窗口", "接着当前进度在插件窗口阅读", com.intellij.icons.AllIcons.Actions.MoveToWindow) {
            override fun getActionUpdateThread() = com.intellij.openapi.actionSystem.ActionUpdateThread.EDT
            override fun actionPerformed(event: com.intellij.openapi.actionSystem.AnActionEvent) { service.attempt { service.navigation.moveToPanel(id) } }
        })
        editor.settings.apply { isUseSoftWraps = true; additionalColumnsCount = 0; isShowIntentionBulb = false }
        (editor as? com.intellij.openapi.editor.ex.EditorEx)?.highlighter = com.intellij.openapi.editor.highlighter.EditorHighlighterFactory.getInstance().createEditorHighlighter(project, "tutorial.md")
        editor.putUserData(tutorialActionsKey, actions)
        com.intellij.openapi.application.ApplicationManager.getApplication().messageBus.connect(lifetime)
            .subscribe(com.intellij.openapi.editor.colors.EditorColorsManager.TOPIC, this)
        add(body, BorderLayout.CENTER)
        editor.caretModel.moveToOffset(initialReading.caret.coerceIn(0, editor.document.textLength))
        editor.document.addDocumentListener(object : DocumentListener {
            override fun documentChanged(event: DocumentEvent) { actions.dismiss(); timer.restart() }
        }, lifetime)
        editor.selectionModel.addSelectionListener(object : SelectionListener {
            override fun selectionChanged(event: SelectionEvent) = sourceSelection()
        }, lifetime)
        editor.addEditorMouseListener(object : EditorMouseListener {
            override fun mouseExited(event: EditorMouseEvent) { actions.leave(editor.contentComponent) }
            override fun mousePressed(event: EditorMouseEvent) {
                if (SwingUtilities.isRightMouseButton(event.mouseEvent)) { sourceSelection(); actions.suspendForMenu() } else actions.beginSelection()
            }
            override fun mouseReleased(event: EditorMouseEvent) {
                if (!SwingUtilities.isRightMouseButton(event.mouseEvent)) { sourceSelection(); actions.endSelection() }
            }
        }, lifetime)
        editor.addEditorMouseMotionListener(object : EditorMouseMotionListener {
            override fun mouseMoved(event: EditorMouseEvent) {
                val offset = event.offset
                val point = event.mouseEvent.point
                val start = editor.offsetToXY(offset)
                val end = editor.offsetToXY((offset + 1).coerceAtMost(editor.document.textLength))
                val width = if (end.y == start.y) end.x - start.x else editor.colorsScheme.editorFontSize
                if (java.awt.Rectangle(start.x, start.y, width, editor.lineHeight).contains(point))
                    actions.hover(editor.contentComponent, offset, Point(point.x + 8, point.y + editor.lineHeight))
                else actions.leave(editor.contentComponent)
            }
        }, lifetime)
        preview.addCaretListener {
            if (!preview.rebuilding && !syncing) {
                readingToRestore = null
                displayGeneration++
            }
            if (displayingAnswer) { actions.changed(preview, null, Point(), false); return@addCaretListener }
            val p = preview.modelToView2D(preview.caretPosition)?.bounds?.let { Point(it.x, it.y + it.height + 4) } ?: Point()
            actions.changed(preview, preview.selectedSource(), p, showPopup = !preview.rebuilding)
        }
        preview.addMouseListener(object : MouseAdapter() {
            override fun mouseExited(event: MouseEvent) { actions.leave(preview) }
            override fun mousePressed(event: MouseEvent) {
                if (SwingUtilities.isRightMouseButton(event)) { actions.changed(preview, preview.selectedSource(), event.point); actions.suspendForMenu() }
                else actions.beginSelection()
            }
            override fun mouseReleased(event: MouseEvent) {
                if (!SwingUtilities.isRightMouseButton(event)) { actions.endSelection(); preview.openLink(event.point) }
            }
        })
        preview.addMouseMotionListener(object : MouseMotionAdapter() {
            override fun mouseMoved(event: MouseEvent) {
                if (displayingAnswer) return
                val source = preview.hoverSourceAt(event.point)
                if (source == null) actions.leave(preview) else actions.hover(preview, source, Point(event.x + 8, event.y + 20))
            }
        })
        editor.contentComponent.addFocusListener(object : java.awt.event.FocusAdapter() {
            override fun focusGained(event: java.awt.event.FocusEvent) = sourceSelection()
        })
        preview.addFocusListener(object : java.awt.event.FocusAdapter() {
            override fun focusGained(event: java.awt.event.FocusEvent) {
                if (displayingAnswer) return
                actions.changed(preview, preview.selectedSource(), preview.modelToView2D(preview.caretPosition)?.bounds?.location ?: Point())
            }
        })
        installNativeMenu(preview) {
            actions.suspendForMenu()
            if (displayingAnswer) return@installNativeMenu listOf(
                NativeMenuItem("复制", preview.selectedText != null) { preview.copy() },
                NativeMenuItem("追问此处", !service.store.readOnly) { askFromTutorial() },
            )
            listOf(NativeMenuItem("复制", preview.selectedText != null) { preview.copy() },
                NativeMenuItem("全选") { preview.selectAll() },
                NativeMenuItem("写笔记", preview.selectedSource() != null) { actions.create("note") },
                NativeMenuItem("追问此处", preview.selectedSource() != null) { actions.create("question") }) + navigationItems(preview)
        }
        val popupKey = object : KeyAdapter() {
            override fun keyPressed(event: KeyEvent) {
                if (event.keyCode == KeyEvent.VK_ESCAPE) actions.dismiss()
                else if (event.keyCode == KeyEvent.VK_CONTEXT_MENU || event.keyCode == KeyEvent.VK_F10 && event.isShiftDown) actions.suspendForMenu()
            }
        }
        preview.addKeyListener(popupKey); editor.contentComponent.addKeyListener(popupKey)
        editor.scrollingModel.addVisibleAreaListener(object : VisibleAreaListener {
            override fun visibleAreaChanged(event: VisibleAreaEvent) { restoreReadingWhenReady(); syncFromEditor() }
        }, lifetime)
        previewScroll.viewport.addChangeListener { restoreReadingWhenReady(); syncFromPreview() }
        preview.addComponentListener(object : java.awt.event.ComponentAdapter() {
            override fun componentResized(event: java.awt.event.ComponentEvent) = uiRead { restoreReadingWhenReady() }
        })
        (editor as? com.intellij.openapi.editor.ex.EditorEx)?.addPropertyChangeListener(java.beans.PropertyChangeListener { timer.restart() }, lifetime)
        registration = service.registerView(id, this)
        refresh()
        display(mode, false)
        com.intellij.openapi.application.ApplicationManager.getApplication().invokeLater {
            if (!closed) uiRead { restoreReadingWhenReady() }
        }
    }

    /** 先等正文有实际布局再恢复一次；不能让迟到的初始化覆盖后续滚动。 */
    private fun restoreReadingWhenReady() {
        val reading = readingToRestore ?: return
        if (closed || syncing || refreshing) return
        val ready = if (mode == TutorialDisplayMode.EDIT) editor.scrollingModel.visibleArea.let { it.width > 0 && it.height > 0 }
            else preview.width > 0 && previewScroll.viewport.extentSize.height > 0 && preview.height >= preview.preferredSize.height
        if (!ready) return
        readingToRestore = null
        syncing = true
        try {
            editor.caretModel.moveToOffset(reading.caret.coerceIn(0, editor.document.textLength))
            editor.scrollingModel.disableAnimation()
            try { editor.scrollingModel.scrollVertically(reading.scroll) }
            finally { editor.scrollingModel.enableAnimation() }
            // 新预览的光标也放在恢复位置，避免 Swing 的延迟光标可见性任务滚回开头。
            preview.caretPosition = preview.model.visibleAt(reading.previewSource).coerceIn(0, preview.document.length)
            preview.followSource(reading.previewSource)
        } finally { syncing = false }
    }

    fun navigationItems(anchor: javax.swing.JComponent) = listOf(
        NativeMenuItem("批注索引") { actions.index(anchor) },
        NativeMenuItem("关联源码", service.store.record(id).sourceIds.isNotEmpty()) {
            actions.sources(anchor)
        },
    )

    override fun openStepQuestion(draft: TutorialAnnotation) = floating.open(draft)

    override fun refreshSteps() {
        actions.dismiss()
        preview.select(0, 0)
        refresh()
    }

    private fun prepareSteps() {
        steps.prepare()
        preview.sourceRange = steps.current?.range.takeIf { stepMode && steps.answer == null }
        preview.supplementalMarkdown = if (stepMode) steps.answer?.answer
            else detailAnswerId?.let { answerId -> service.store.annotations(id).firstOrNull { it.id == answerId }?.answer }
    }

    private fun askFromTutorial() = service.attempt {
        openStepQuestion(steps.question(preview.selectedText, preview.selectedSource().takeIf { steps.answer == null }))
    }

    /** 目录指定的位置优先于旧阅读进度，等视图完成布局后再恢复滚动。 */
    internal fun showDetail(point: TutorialStep?) {
        if (mode == TutorialDisplayMode.STEPS || mode == TutorialDisplayMode.EDIT && point?.answerId != null) {
            display(TutorialDisplayMode.PREVIEW)
        }
        val wasAnswer = detailAnswerId != null
        detailAnswerId = point?.answerId
        if (point == null) {
            if (wasAnswer) refresh()
            return
        }
        steps.select(point.id)
        displayGeneration++
        val caret = point.start.coerceIn(0, editor.document.textLength)
        editor.caretModel.moveToOffset(caret)
        readingToRestore = captureReading().copy(
            caret = caret,
            scroll = editor.offsetToXY(caret).y,
            previewSource = if (point.answerId == null) caret else 0,
        )
        restoreReadingWhenReady()
    }

    private fun sourceSelection() {
        if (closed) return
        uiRead {
            val selection = editor.selectionModel
            val point = editor.offsetToXY(selection.selectionEnd).apply { translate(8, editor.lineHeight + 4) }
            actions.changed(editor.contentComponent, if (selection.hasSelection()) selection.selectionStart until selection.selectionEnd else null, point)
        }
    }
    private fun editorSource(): Int = editor.logicalPositionToOffset(editor.xyToLogicalPosition(Point(0, editor.scrollingModel.verticalScrollOffset)))
    private fun syncFromEditor() {
        if (closed || mode != TutorialDisplayMode.SPLIT || syncing || refreshing) return
        uiRead {
            syncing = true
            try { preview.followSource(editorSource()) } finally { syncing = false }
        }
    }
    private fun syncFromPreview() {
        if (closed || mode != TutorialDisplayMode.SPLIT || syncing || refreshing) return
        uiRead {
            syncing = true
            try { scrollEditorTo(preview.topSource()) } finally { syncing = false }
        }
    }
    private fun scrollEditorTo(source: Int) {
        editor.scrollingModel.disableAnimation()
        try { editor.scrollingModel.scrollVertically(editor.offsetToXY(source.coerceIn(0, editor.document.textLength)).y) }
        finally { editor.scrollingModel.enableAnimation() }
    }
    fun display(next: TutorialDisplayMode, persistCurrent: Boolean = true) {
        val source = readingToRestore?.previewSource ?: if (mode == TutorialDisplayMode.EDIT) editorSource() else preview.topSource()
        if (persistCurrent) saveReading()
        val generation = ++displayGeneration
        if (persistCurrent) readingToRestore = null
        actions.dismiss(); syncing = true
        try {
            mode = next
            body.removeAll(); split.firstComponent = null; split.secondComponent = null
            if (backButton != null) {
                body.add(JPanel(java.awt.FlowLayout(java.awt.FlowLayout.LEADING, com.intellij.util.ui.JBUI.scale(4), 0)).apply {
                    border = com.intellij.util.ui.JBUI.Borders.empty(4, 8)
                    backButton?.let { add(it) }
                }, BorderLayout.NORTH)
            }
            when (next) {
                TutorialDisplayMode.EDIT -> body.add(editor.component, BorderLayout.CENTER)
                TutorialDisplayMode.PREVIEW -> body.add(previewScroll, BorderLayout.CENTER)
                TutorialDisplayMode.SPLIT -> {
                    split.firstComponent = editor.component; split.secondComponent = previewScroll
                    split.proportion = divider.coerceIn(0.15, 0.85).toFloat()
                    body.add(split, BorderLayout.CENTER)
                }
                TutorialDisplayMode.STEPS -> body.add(previewScroll, BorderLayout.CENTER)
            }
            prepareSteps()
            preview.refresh()
            steps.active(next == TutorialDisplayMode.STEPS && isShowing)
            if (persistCurrent && next == TutorialDisplayMode.STEPS) steps.enter()
            body.revalidate(); body.repaint()
            if (persistCurrent) com.intellij.openapi.application.ApplicationManager.getApplication().invokeLater {
                if (!closed && generation == displayGeneration && mode == next) uiRead {
                    syncing = true
                    try {
                        scrollEditorTo(source)
                        preview.followSource(source)
                    } finally { syncing = false }
                }
            }
        } finally { syncing = false }
    }
    fun refresh() {
        if (closed) return
        refreshing = true
        try {
            prepareSteps()
            val source = preview.refresh()
            marks.refresh()
            preview.followSource(source)
            if (mode == TutorialDisplayMode.SPLIT) scrollEditorTo(source)
        } finally { refreshing = false }
        toolTipText = service.store.writeFailure?.let { "保存失败：${it.message}" }
    }
    internal fun captureReading(): TutorialReadingState {
        if (mode == TutorialDisplayMode.SPLIT) divider = split.proportion.toDouble()
        val reading = service.store.reading(id, panel)
        return reading.copy(caret = editor.caretModel.offset, scroll = readingToRestore?.scroll ?: editor.scrollingModel.verticalScrollOffset,
            mode = mode, previewSource = readingToRestore?.previewSource ?: preview.topSource(), divider = divider,
            stepId = steps.stepId, followSource = steps.followSource)
    }
    private fun saveReading() {
        if (service.store.readOnly || service.store.isUnavailable(id)) return
        service.store.saveReading(id, captureReading(), panel)
    }
    internal fun enterStep() = steps.enter()
    fun active(value: Boolean) { floating.active(value); actions.active(value); steps.active(value && mode == TutorialDisplayMode.STEPS); if (value) timer.restart() }
    override fun globalSchemeChange(scheme: com.intellij.openapi.editor.colors.EditorColorsScheme?) { timer.restart() }
    override fun close() {
        if (closed) return
        closed = true; registration?.close(); timer.stop(); subscription.close(); fonts.close()
        answerSelection.close(); preview.close(); saveReading(); steps.close(); actions.close(); floating.close(); marks.close()
        editor.putUserData(tutorialActionsKey, null)
        Disposer.dispose(lifetime); EditorFactory.getInstance().releaseEditor(editor)
    }
}

/** 公共返回操作由详情宿主提供，阅读模式只决定它与哪些控件同行。 */
internal data class TutorialBack(val label: String, val action: () -> Unit)
