package com.lessplain.ide.results

import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.project.Project
import com.intellij.openapi.wm.ToolWindowManager
import javax.swing.SwingUtilities
import javax.swing.Timer

/** 项目结果通知的批处理计时和弹窗动作，与图的导航状态独立。 */
internal class ResultNotifications(
    private val project: Project,
    private val resultInbox: ResultInbox,
    private val showResult: (PendingResult) -> Unit,
) : AutoCloseable {
    @Volatile private var disposed = false
    private val notificationTimer = Timer(180) { notifyPendingResults() }.apply { isRepeats = false }

    fun schedule() {
        SwingUtilities.invokeLater { if (!disposed && !project.isDisposed) notificationTimer.restart() }
    }

    private fun notifyPendingResults() {
        val fresh = resultInbox.pending().filterNot { it.notified }
        val group = NotificationGroupManager.getInstance().getNotificationGroup("code.comprehension.results")
        fresh.forEach { result ->
            val notification = group.createNotification(resultNotificationTitle(listOf(result)), NotificationType.INFORMATION)
            notification.addAction(NotificationAction.createSimple("查看结果") {
                if (!disposed && !project.isDisposed) {
                    showResult(result)
                    ToolWindowManager.getInstance(project).getToolWindow("Understanding")?.activate(null)
                    notification.expire()
                }
            })
            notification.notify(project)
        }
        if (fresh.isNotEmpty()) resultInbox.markNotified(fresh.mapTo(mutableSetOf()) { it.key })
    }

    override fun close() {
        disposed = true
        notificationTimer.stop()
    }
}
