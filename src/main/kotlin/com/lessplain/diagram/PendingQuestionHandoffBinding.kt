package com.lessplain.diagram

import com.lessplain.ide.UnifiedPendingHandoff
import com.lessplain.ide.UnderstandingService
import com.lessplain.ui.showUnifiedPending

/** 图编辑器和工具窗口共用项目待发清单。 */
internal fun UnderstandingDiagram.bindPendingQuestionHandoff(service: UnderstandingService): AutoCloseable {
    val handoff = service.project.getService(UnifiedPendingHandoff::class.java)
    val control = controls.pendingQuestions
    return handoff.subscribe {
        control.update(handoff.items.size, { showUnifiedPending(control.button, handoff) }, handoff.error)
        controls.arrangeSide(width, height)
        repaint()
    }
}
