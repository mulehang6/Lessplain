package com.lessplain.ui

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.ToggleAction
import com.lessplain.ide.UnderstandingService
import com.lessplain.ui.components.TitleActionIcon
import com.lessplain.ui.components.TitleActionKind

internal class UnderstandingHistoryAction(private val service: UnderstandingService) :
    AnAction("图", "打开图历史", TitleActionIcon(TitleActionKind.GRAPH)) {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.EDT

    override fun update(event: AnActionEvent) {
        val unread = service.resultInbox.pending().isNotEmpty()
        event.presentation.icon = TitleActionIcon(TitleActionKind.GRAPH, unread)
        event.presentation.description = if (unread) "打开图历史，有未读" else "打开图历史"
    }

    override fun actionPerformed(event: AnActionEvent) {
        service.showHistory()
    }
}

internal class UnderstandingSplitAction(private val service: UnderstandingService) :
    ToggleAction("上下分屏", "同时查看图和教程", TitleActionIcon(TitleActionKind.STACKED)) {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.EDT

    override fun isSelected(event: AnActionEvent): Boolean = service.panelDisplay.split

    override fun setSelected(event: AnActionEvent, state: Boolean) {
        if (state != service.panelDisplay.split) service.togglePanelSplit()
    }
}
