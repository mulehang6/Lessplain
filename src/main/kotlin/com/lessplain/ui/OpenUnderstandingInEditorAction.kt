package com.lessplain.ui

import com.intellij.icons.AllIcons
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.project.Project
import com.lessplain.diagram.openRecordInEditor
import com.lessplain.ide.UnderstandingService
import com.lessplain.ide.canvas.PanelPage

/** 从工具窗口标题栏打开选中记录。 */
internal class OpenUnderstandingInEditorAction(
    private val project: Project,
    private val service: UnderstandingService,
) : AnAction("在编辑器打开", null, AllIcons.Actions.OpenNewTab) {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.EDT

    override fun update(event: AnActionEvent) {
        event.presentation.isEnabled = service.panelPage == PanelPage.TUTORIAL && service.panelTutorialId != null ||
            service.panelPage == PanelPage.CANVAS && service.panelRecordId != null
    }

    override fun actionPerformed(event: AnActionEvent) {
        service.panelTutorialId?.takeIf { service.panelPage == PanelPage.TUTORIAL }?.let { id ->
            val tutorials = project.getService(com.lessplain.tutorial.TutorialService::class.java)
            tutorials.attempt { tutorials.open(id) }
            return
        }
        val layer = service.panelLayers.lastOrNull()
        val id = layer?.recordId ?: service.panelRecordId ?: return
        val record = service.storage.record(id) ?: return
        openRecordInEditor(project, record, layer?.nodeId, resetSourceNavigation = true)
    }
}
