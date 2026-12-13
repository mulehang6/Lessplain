package com.lessplain.tutorial.catalog

import com.lessplain.ide.uiRead
import com.lessplain.tutorial.TutorialService
import com.lessplain.tutorial.reading.TutorialReadingSession
import com.lessplain.tutorial.markdown.tutorialReadingSteps

/** 目录树持有一个无独立界面的讲解会话，复用规范 Document、定位和气泡生命周期。 */
internal class TutorialCatalogReading(
    private val service: TutorialService,
    private val selectedEntry: (String) -> String?,
    private val changed: (String, String, String?) -> Unit,
) : AutoCloseable {
    private var view: TutorialReadingSession? = null
    private val follow = com.intellij.ui.components.JBCheckBox("跟随源码", true).apply {
        addActionListener { view?.steps?.setFollowing(isSelected) }
    }
    private val locate = com.lessplain.ui.components.compactIconButton(com.intellij.icons.AllIcons.General.Locate, "定位当前讲解") { view?.steps?.locate() }.apply { isEnabled = false }
    private val notice = javax.swing.JLabel()
    private val repair = javax.swing.JButton("复制更新上下文").apply {
        isVisible = false
        addActionListener { view?.steps?.copyStaleSource() }
    }
    val controls = javax.swing.JPanel(java.awt.FlowLayout(java.awt.FlowLayout.LEADING)).apply { add(follow); add(locate); add(notice); add(repair) }

    fun select(id: String, step: String) = uiRead {
        if (view?.id != id) {
            close()
            view = TutorialReadingSession(service, id, { point -> changed(id, point, view?.catalogEntryId) }, ::updateNotice, controls)
        }
        view?.catalogEntryId = selectedEntry(id)
        follow.isSelected = view!!.steps.followSource
        locate.isEnabled = true
        view?.steps?.select(step)
    }

    fun continueIn(item: CatalogItem, delta: Int) {
        val id = requireNotNull(item.tutorialId)
        val points = tutorialReadingSteps(service.document(id).text, service.store.annotations(id))
        val point = if (delta < 0) points.lastOrNull() else points.firstOrNull()
        if (point == null) {
            detail(id)
        } else {
            select(id, point.id)
            view?.steps?.takeUnless { it.followSource }?.locate()
        }
    }

    fun detail(id: String, step: String? = null) = uiRead {
        val point = step?.let { selected ->
            view?.takeIf { it.id == id }?.steps?.find(selected)
                ?: tutorialReadingSteps(service.document(id).text, service.store.annotations(id)).firstOrNull { it.id == selected }
        }
        close()
        service.navigation.openDetail(id, point)
    }

    private fun updateNotice() {
        notice.text = view?.steps?.notice.orEmpty()
        repair.isVisible = view?.steps?.staleSourceId != null
    }

    override fun close() {
        view?.close()
        view = null
        locate.isEnabled = false
        updateNotice()
    }
}
