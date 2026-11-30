package com.lessplain.diagram.binding

import com.lessplain.core.graph.SourceNode
import com.lessplain.diagram.UnderstandingDiagram
import com.lessplain.ide.UnderstandingService

/** 节点复制冻结点击来源，任务由具体画布拥有，关闭画布不能再覆盖剪贴板。 */
internal fun UnderstandingDiagram.bindNodeContextCopy(
    service: UnderstandingService,
    sourceOf: (String) -> SourceNode?,
): AutoCloseable {
    var closed = false
    var task: AutoCloseable? = null
    val subscription = onCopyNodeContext { id ->
        if (!closed) sourceOf(id)?.let { source ->
            task?.close()
            task = service.copyNodeContext(source.record, source.nodeId) {
                if (!closed && !disposed) showCopied(id)
            }
        }
    }
    return AutoCloseable {
        closed = true
        subscription.close()
        task?.close()
    }
}
