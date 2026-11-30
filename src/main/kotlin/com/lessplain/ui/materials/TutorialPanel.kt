package com.lessplain.ui.materials

import com.intellij.openapi.actionSystem.ActionManager
import com.lessplain.ide.UnderstandingService
import com.lessplain.ide.uiRead
import com.lessplain.tutorial.TutorialReadingState
import com.lessplain.tutorial.editor.TutorialBack
import com.lessplain.tutorial.editor.TutorialEditorView
import java.awt.BorderLayout
import javax.swing.JPanel

/** 工具窗口中的教程正文，复用独立编辑器使用的文档与阅读状态。 */
internal class TutorialPanel(
    service: UnderstandingService,
    val tutorialId: String,
    reading: TutorialReadingState? = null,
    back: () -> Unit,
) : JPanel(BorderLayout()), AutoCloseable {
    val view = uiRead { TutorialEditorView(service.project, tutorialId, panel = true, reading = reading, back = TutorialBack("返回目录", back)) }
    private var closed = false

    init {
        val toolbar = ActionManager.getInstance().createActionToolbar("Lessplain.Tutorial", view.tabActions, true)
        toolbar.targetComponent = view
        add(toolbar.component, BorderLayout.NORTH)
        add(view, BorderLayout.CENTER)
        addHierarchyListener { event ->
            if (!closed && event.changeFlags and java.awt.event.HierarchyEvent.SHOWING_CHANGED.toLong() != 0L) view.active(isShowing)
        }
        getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(javax.swing.KeyStroke.getKeyStroke("ESCAPE"), "backFromTutorial")
        actionMap.put("backFromTutorial", object : javax.swing.AbstractAction() {
            override fun actionPerformed(event: java.awt.event.ActionEvent) = back()
        })
    }

    override fun close() {
        if (closed) return
        closed = true
        uiRead { view.close() }
        removeAll()
    }
}
