package com.lessplain.diagram.controls

import com.intellij.icons.AllIcons
import com.intellij.ide.setToolTipText
import com.intellij.openapi.util.text.HtmlChunk
import com.lessplain.core.graph.SourceNode
import com.lessplain.diagram.UnderstandingDiagram
import com.lessplain.ide.UnderstandingService
import com.lessplain.ide.source.copyStaleSource
import com.lessplain.ide.source.sourceAnchor
import javax.swing.JLabel
import javax.swing.SwingConstants

/** 画布只为提示图标留位置，完整定位原因由悬停提示和无障碍名称提供。 */
internal class DiagramSourceStatus : JLabel(AllIcons.General.Warning, SwingConstants.CENTER) {
    init {
        isFocusable = false
        isOpaque = false
        isVisible = false
    }

    fun showMessage(message: String?) {
        val accessibility = getAccessibleContext()
        if (accessibility.accessibleName == message.orEmpty() && isVisible == (message != null)) return
        if (message != null) setToolTipText(HtmlChunk.text(message)) else toolTipText = null
        accessibility.accessibleName = message.orEmpty()
        isVisible = message != null
        parent?.revalidate()
        parent?.repaint()
    }

    fun showForSelection(message: String?, source: Pair<String, String>?, selection: Pair<String?, String?>) {
        showMessage(message.takeIf { source != null && source == selection })
    }
}

/** 定位提示仅属于选中的源码节点，无关画布保持无提示。 */
internal fun UnderstandingDiagram.bindSourceLocationFeedback(
    service: UnderstandingService,
    sourceAt: (String) -> SourceNode?,
): AutoCloseable {
    var closed = false
    fun refresh() {
        if (closed || disposed) return
        val source = currentNodeId?.let(sourceAt)
        sourceStatus.showForSelection(service.sourceLocationMessage,
            source?.let { it.record.id to it.nodeId }, service.activeRecordId to service.activeNodeId)
        controls.showSourceRepair(source?.takeIf { sourceStatus.isVisible && it.sourceAnchor() != null }
            ?.let { { service.copyStaleSource(it) } })
    }
    val changed = service.onChanged(::refresh)
    val selected = service.onSelectionChanged { _, _ -> refresh() }
    refresh()
    return AutoCloseable {
        closed = true
        changed.close()
        selected.close()
        sourceStatus.showMessage(null)
        controls.showSourceRepair(null)
    }
}
