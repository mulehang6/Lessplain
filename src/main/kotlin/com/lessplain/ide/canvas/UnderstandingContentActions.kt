package com.lessplain.ide.canvas

import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.project.Project
import com.lessplain.ide.UnderstandingService
import com.lessplain.ide.results.NodeQuestionPresentation
import com.lessplain.ide.results.nodeQuestionPresentation
import com.lessplain.ide.source.question.SourceSelectionQuestionSession
import com.lessplain.model.UnderstandingQuestion
import com.lessplain.model.UnderstandingRecord
import com.lessplain.storage.records.editPendingQuestion
import com.lessplain.storage.records.renameNodeLabel
import com.lessplain.storage.records.updateDisplayTitle
import com.lessplain.ui.canvas.CanvasEditorStyle
import com.lessplain.ui.questions.SelectedCodePreview
import com.lessplain.ui.questions.questionEditorTitle
import java.awt.Component
import java.awt.KeyboardFocusManager
import java.awt.Point

/** 工具窗口和编辑器画布共用与来源绑定的修改操作；会话管理临时界面状态。 */
internal class UnderstandingContentActions(private val service: UnderstandingService, private val project: Project) :
    AutoCloseable {
    internal val sourceQuestions = SourceSelectionQuestionSession(service)
    private val sessions = mutableMapOf<Component, CanvasContentSession>()
    private val canvasDrafts = mutableMapOf<CanvasDraftHost, CanvasContentDrafts>()

    /** 草稿跟随逻辑画布，内部图组件因修订重建时不销毁输入。 */
    fun attachCanvas(owner: Component, host: CanvasDraftHost) { session(owner, host) }

    internal fun draftsFor(host: CanvasDraftHost): CanvasContentDrafts = canvasDrafts.getOrPut(host) { CanvasContentDrafts() }

    private fun session(owner: Component, host: CanvasDraftHost? = null): CanvasContentSession = sessions.getOrPut(owner) {
        val drafts = host?.let(::draftsFor) ?: CanvasContentDrafts()
        CanvasContentSession(service, project, owner, { sessions.remove(owner) }, ::addNote, ::editNote, drafts)
    }

    fun addNodeNote(
        record: UnderstandingRecord, nodeId: String,
        component: Component? = KeyboardFocusManager.getCurrentKeyboardFocusManager().focusOwner, point: Point = Point()
    ) {
        if (component != null) addNote(CanvasNoteTarget(record, nodeId), component, point)
    }

    private fun addNote(source: CanvasNoteTarget, component: Component, point: Point) {
        if (service.readOnly) return
        val (record, id, isEdge) = source
        val node = if (isEdge) null else (record.graph.nodes.firstOrNull { it.id == id } ?: return)
        val title = if (isEdge) edgeNoteTitle(record, id) ?: return else "提问"
        val style = if (isEdge) CanvasEditorStyle.STANDARD else CanvasEditorStyle.COMPACT_QUESTION
        val anchor = node?.let { service.selectedAnchor(record, it) }
        val fixedPath = (service.graphStates.get(GraphLayerKey(record.id)).browse
            ?: service.storage.browse(record.id))?.staticPath.orEmpty().toList()
        session(component).edit(source.key(""), title, "", point, true, style) { text ->
            val context = service.core.captureContext(
                record.id, node?.id, anchor, fixedPath,
                edgeId = id.takeIf { isEdge }, expectedRevision = record.revision,
            )
            service.core.prepareQuestion(text, context.token)
        }
    }

    private fun editNote(
        source: CanvasNoteTarget, note: UnderstandingQuestion,
        component: Component, point: Point
    ) {
        if (service.readOnly) return
        val target = session(component)
        target.prepare({
            if (source.isEdge) {
                val context = service.repository.getContext(note.contextToken)
                val edge = requireNotNull(context.edgeSource)
                check(context.recordId == source.record.id && edge.edge.id == source.id) { "问题不属于当前连线" }
                NodeQuestionPresentation(questionEditorTitle("${edge.fromLabel} → ${edge.toLabel}"), null)
            } else nodeQuestionPresentation(service.repository, source.record.id, source.id, note)
        }) { presentation ->
            target.edit(
                source.key(note.id), presentation.title, note.text, point, true,
                selectionPreview = presentation.anchor?.let { SelectedCodePreview(project, it) }) { text ->
                service.repository.editPendingQuestion(note.id, text)
            }
        }
    }

    fun showNodeNotes(record: UnderstandingRecord, nodeId: String, component: Component, point: Point) =
        session(component).show(CanvasNoteTarget(record, nodeId), point)

    fun showEdgeNotes(record: UnderstandingRecord, edgeId: String, component: Component, point: Point) =
        session(component).show(CanvasNoteTarget(record, edgeId, isEdge = true), point)

    private fun edgeNoteTitle(record: UnderstandingRecord, id: String): String? {
        val edge = record.graph.edges.firstOrNull { it.id == id } ?: return null
        val from = record.graph.nodes.first { it.id == edge.from }.label
        val to = record.graph.nodes.first { it.id == edge.to }.label
        return questionEditorTitle("$from → $to")
    }

    fun onDraftNotesChanged(component: Component, listener: (Set<Pair<String, String>>) -> Unit): AutoCloseable =
        session(component).onDraftNotesChanged(listener)

    fun editRecordTitle(
        recordId: String,
        component: Component? = KeyboardFocusManager.getCurrentKeyboardFocusManager().focusOwner, point: Point = Point()
    ) {
        if (service.readOnly || component == null) return
        val target = session(component)
        target.prepare({ service.storage.loadRecord(recordId) }) { record ->
            target.edit(
                "title:$recordId", "编辑标题", record.displayTitle ?: record.question, point, false,
                afterSave = { service.refreshOpenDiagrams(recordId) }
            ) { value ->
                service.repository.updateDisplayTitle(recordId, value, record.revision)
                service.storage.loadRecord(recordId)
            }
        }
    }

    /** 只修改真实节点标签，复用图版本事务保留来源、身份与批注。 */
    fun renameNode(record: UnderstandingRecord, nodeId: String, component: Component, point: Point) {
        if (service.readOnly) return
        val node = record.graph.nodes.firstOrNull { it.id == nodeId } ?: return
        session(component).edit("node-label:${record.id}:$nodeId", "重命名节点", node.label, point, false,
            afterSave = { service.refreshOpenDiagrams(record.id) }) { label ->
            service.repository.renameNodeLabel(record.id, nodeId, label, record.revision)
            service.storage.loadRecord(record.id)
        }
    }

    fun notifyQuestionCopy(message: String, error: Boolean) {
        if (!project.isDisposed) NotificationGroupManager.getInstance()
            .getNotificationGroup("code.comprehension.results")
            .createNotification(message, if (error) NotificationType.ERROR else NotificationType.INFORMATION)
            .notify(project)
    }

    override fun close() {
        sourceQuestions.close()
        sessions.values.toList().forEach { it.close() }
        sessions.clear()
        canvasDrafts.values.forEach(CanvasContentDrafts::clear)
        canvasDrafts.clear()
    }
}

/** 编辑器和工具窗口的输入互不覆盖；同一宿主的版本刷新共享草稿。 */
internal data class CanvasDraftHost(val layer: GraphLayerKey, val editor: Boolean)
