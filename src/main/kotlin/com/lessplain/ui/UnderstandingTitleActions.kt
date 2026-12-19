package com.lessplain.ui

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.lessplain.ide.UnderstandingService
import com.lessplain.ui.components.TitleActionIcon

internal class UnderstandingHistoryAction(private val service: UnderstandingService) :
    AnAction("图", "打开图历史", TitleActionIcon()) {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.EDT

    override fun update(event: AnActionEvent) {
        val unread = service.resultInbox.pending().isNotEmpty()
        event.presentation.icon = TitleActionIcon(unread)
        event.presentation.description = if (unread) "打开图历史，有未读" else "打开图历史"
    }

    override fun actionPerformed(event: AnActionEvent) {
        service.showHistory()
    }
}
