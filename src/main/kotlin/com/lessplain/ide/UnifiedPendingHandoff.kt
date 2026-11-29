package com.lessplain.ide

import com.intellij.openapi.Disposable
import com.intellij.openapi.components.Service
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.project.Project
import com.lessplain.core.LatestBackgroundRead
import com.lessplain.core.PendingQuestionCopy
import com.lessplain.core.cancellationAwareResult
import com.lessplain.core.replaceQuestionClipboard
import com.lessplain.storage.cancelPendingQuestion
import com.lessplain.storage.projectPendingQuestions
import com.lessplain.tutorial.TutorialService
import javax.swing.Timer

internal enum class PendingSourceKind { GRAPH_QUESTION, TUTORIAL_QUESTION }

internal data class UnifiedPendingItem(
    val id: String,
    val kind: PendingSourceKind,
    val title: String,
    val locationLabel: String,
    val questionText: String,
    val graphScopeId: String? = null,
    val tutorialId: String? = null,
    val contextId: String? = null,
)

/** 待发清单是图和教程待答记录的只读快照，删除仍由原存储处理。 */
@Service(Service.Level.PROJECT)
internal class UnifiedPendingHandoff(private val project: Project) : Disposable {
    private val graphs = project.getService(UnderstandingService::class.java)
    private val tutorials get() = project.getService(TutorialService::class.java)
    private val listeners = mutableSetOf<() -> Unit>()
    var items = emptyList<UnifiedPendingItem>()
        private set
    var error: String? = null
        private set
    private val timer: Timer = Timer(160) { refresh() }.apply { isRepeats = false }
    private var tutorialChanges: AutoCloseable? = null
    private val reader = LatestBackgroundRead<List<UnifiedPendingItem>>(graphs::readBackground) { result ->
        result.onSuccess {
            items = it
            if (tutorialChanges == null) {
                tutorialChanges = project.getServiceIfCreated(TutorialService::class.java)?.onChanged { timer.restart() }
                if (tutorialChanges != null) timer.restart()
            }
        }
        error = result.exceptionOrNull()?.message
        listeners.toList().forEach { it() }
    }
    private val graphChanges = graphs.onChanged { timer.restart() }
    val canRemove get() = !graphs.readOnly && project.getServiceIfCreated(TutorialService::class.java)?.store?.readOnly == false

    init { timer.start() }

    fun subscribe(listener: () -> Unit): AutoCloseable {
        listeners += listener
        listener()
        return AutoCloseable { listeners -= listener }
    }

    private fun refresh() = reader.request {
        val graphItems = graphs.repository.projectPendingQuestions()
        val titles = tutorials.store.list().associate { it.id to it.title }
        graphItems + tutorials.store.annotations().mapNotNull { item ->
            val title = titles[item.materialId] ?: return@mapNotNull null
            if (item.kind != "question" || item.status != "pending") return@mapNotNull null
            UnifiedPendingItem(item.id, PendingSourceKind.TUTORIAL_QUESTION, title, item.stepId.orEmpty(),
                item.text, tutorialId = item.materialId, contextId = item.contextId)
        }
    }

    fun copy(selected: List<UnifiedPendingItem>) {
        if (selected.isEmpty()) return
        val clipboard = CopyPasteManager.getInstance()
        cancellationAwareResult {
            replaceQuestionClipboard(PendingQuestionCopy(formatUnifiedPending(selected), selected.size),
                { clipboard.contents }, clipboard::setContents)
        }.onSuccess { graphs.contentActions.notifyQuestionCopy("已复制 ${selected.size} 条待发问题", false) }
            .onFailure { graphs.contentActions.notifyQuestionCopy(it.message ?: "无法写入剪贴板", true) }
    }

    fun remove(item: UnifiedPendingItem) {
        graphs.readBackground({
            when (item.kind) {
                PendingSourceKind.GRAPH_QUESTION -> graphs.repository.cancelPendingQuestion(item.id)
                PendingSourceKind.TUTORIAL_QUESTION -> tutorials.cancelPendingQuestion(item.id)
            }
        }) { result ->
            result.onSuccess { graphs.notifyChanged() }
                .onFailure { graphs.contentActions.notifyQuestionCopy(it.message ?: "无法移除待发问题", true) }
        }
    }

    override fun dispose() {
        timer.stop()
        graphChanges.close()
        tutorialChanges?.close()
        reader.close()
        listeners.clear()
    }
}

internal fun formatUnifiedPending(items: List<UnifiedPendingItem>): String = buildString {
    appendLine("请逐条读取 Lessplain 待答问题及冻结上下文，并将答复写回原问题 ID。")
    items.forEachIndexed { index, item ->
        appendLine()
        appendLine("${index + 1}. ${item.title}${item.locationLabel.takeIf(String::isNotBlank)?.let { " · $it" }.orEmpty()}")
        appendLine("问题 ID：${item.id}")
        item.graphScopeId?.let { appendLine("根图 ID：$it（lessplain_graph_read）") }
        item.tutorialId?.let { appendLine("教程 ID：$it（lessplain_tutorial_read）") }
        item.contextId?.let { appendLine("上下文 ID：$it（lessplain_context）") }
        appendLine(item.questionText)
    }
}
