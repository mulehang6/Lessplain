package com.lessplain.tutorial

import com.lessplain.ide.uiRead

/** 目录树持有一个无独立界面的讲解会话，复用规范 Document、定位和气泡生命周期。 */
internal class TutorialCatalogReading(private val service: TutorialService, private val changed: (String, String) -> Unit) : AutoCloseable {
    private var view: TutorialEditorView? = null
    private val follow = com.intellij.ui.components.JBCheckBox("跟随源码", true).apply {
        addActionListener { view?.steps?.setFollowing(isSelected) }
    }
    private val locate = com.lessplain.ui.compactIconButton(com.intellij.icons.AllIcons.General.Locate, "定位当前讲解") { view?.steps?.locate() }.apply { isEnabled = false }
    private val notice = javax.swing.JLabel()
    val controls = javax.swing.JPanel(java.awt.FlowLayout(java.awt.FlowLayout.LEADING)).apply { add(follow); add(locate); add(notice) }

    fun select(id: String, step: String) = uiRead {
        if (view?.id != id || view?.editor?.isDisposed == true) {
            close()
            view = TutorialEditorView(service.project, id, panel = true, reading = service.store.reading(id, true), guided = true).also { reader ->
                reader.onStepSelected = { point -> notice.text = reader.steps.notice; changed(id, point) }
                reader.active(true)
            }
        }
        follow.isSelected = view!!.steps.followSource
        locate.isEnabled = true
        view?.steps?.select(step)
    }

    fun detail(id: String, step: String? = null) = uiRead {
        val point = step?.let { selected -> tutorialReadingSteps(service.document(id).text, service.store.annotations(id)).firstOrNull { it.id == selected } }
        close()
        service.navigation.openDetail(id, point)
    }

    override fun close() { view?.let { it.onStepSelected = null; it.close() }; view = null; locate.isEnabled = false }
}
