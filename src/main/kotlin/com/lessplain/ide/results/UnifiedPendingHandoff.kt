package com.lessplain.ide.results

import com.intellij.openapi.Disposable
import com.intellij.openapi.components.Service
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.project.Project
import com.lessplain.core.background.LatestBackgroundRead
import com.lessplain.core.background.cancellationAwareResult
import com.lessplain.core.replaceQuestionClipboard
import com.lessplain.ide.UnderstandingService
import com.lessplain.model.UnifiedPendingItem
import com.lessplain.storage.questions.cancelPendingQuestion
import com.lessplain.storage.questions.projectPendingQuestions
import javax.swing.Timer

/** 待发清单是图待答记录的只读快照，删除仍由原存储处理。 */
@Service(Service.Level.PROJECT)
internal class UnifiedPendingHandoff(private val project: Project) : Disposable {
    private val graphs = project.getService(UnderstandingService::class.java)
    private val listeners = mutableSetOf<() -> Unit>()
    var items = emptyList<UnifiedPendingItem>()
        private set
    var error: String? = null
        private set
    private val timer: Timer = Timer(160) { refresh() }.apply { isRepeats = false }
    private val reader = LatestBackgroundRead<List<UnifiedPendingItem>>(graphs::readBackground) { result ->
        result.onSuccess {
            items = it
        }
        error = result.exceptionOrNull()?.message
        listeners.toList().forEach { it() }
    }
    private val graphChanges = graphs.onChanged { timer.restart() }
    val canRemove get() = !graphs.readOnly

    init { timer.start() }

    fun subscribe(listener: () -> Unit): AutoCloseable {
        listeners += listener
        listener()
        return AutoCloseable { listeners -= listener }
    }

    private fun refresh() = reader.request {
        graphs.repository.projectPendingQuestions()
    }

    fun copy(selected: List<UnifiedPendingItem>) {
        if (selected.isEmpty()) return
        val clipboard = CopyPasteManager.getInstance()
        cancellationAwareResult {
            replaceQuestionClipboard(formatUnifiedPending(selected),
                { clipboard.contents }, clipboard::setContents)
        }.onSuccess { graphs.contentActions.notifyQuestionCopy("已复制 ${selected.size} 条待发问题", false) }
            .onFailure { graphs.contentActions.notifyQuestionCopy(it.message ?: "无法写入剪贴板", true) }
    }

    fun remove(item: UnifiedPendingItem) {
        graphs.readBackground({
            graphs.repository.cancelPendingQuestion(item.id)
        }) { result ->
            result.onSuccess { graphs.notifyChanged() }
                .onFailure { graphs.contentActions.notifyQuestionCopy(it.message ?: "无法移除待发问题", true) }
        }
    }

    override fun dispose() {
        timer.stop()
        graphChanges.close()
        reader.close()
        listeners.clear()
    }
}

internal fun formatUnifiedPending(items: List<UnifiedPendingItem>): String = buildString {
    appendLine("请逐条读取 Lessplain 待答问题及冻结上下文。用原问题 ID 修订所属图，或在原提问节点或连线创建子图。")
    items.forEachIndexed { index, item ->
        appendLine()
        appendLine("${index + 1}. ${item.title}${item.locationLabel.takeIf(String::isNotBlank)?.let { " · $it" }.orEmpty()}")
        appendLine("问题 ID：${item.id}")
        item.graphScopeId?.let { appendLine("根图 ID：$it（lessplain_graph_read）") }
        item.contextId?.let { appendLine("上下文 ID：$it（lessplain_context）") }
        appendLine(item.questionText)
    }
}
