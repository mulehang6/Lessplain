package com.lessplain.ide.canvas

import com.intellij.openapi.project.Project
import com.lessplain.core.background.LatestBackgroundRead
import com.lessplain.core.background.cancellationAwareResult
import com.lessplain.diagram.UnderstandingDiagram
import com.lessplain.diagram.interaction.noteActionAt
import com.lessplain.diagram.interaction.notePopupAnchor
import com.lessplain.ide.UnderstandingService
import com.lessplain.ide.results.nodeQuestionPresentation
import com.lessplain.model.SourceAnchor
import com.lessplain.model.UnderstandingQuestion
import com.lessplain.model.UnderstandingRecord
import com.lessplain.storage.questions.cancelPendingQuestion
import com.lessplain.storage.questions.pendingQuestionsForEdge
import com.lessplain.storage.questions.pendingQuestionsForNode
import com.lessplain.ui.canvas.CanvasEditorPopup
import com.lessplain.ui.canvas.CanvasEditorStyle
import com.lessplain.ui.canvas.CanvasTextDraft
import com.lessplain.ui.questions.NodeNoteDraft
import com.lessplain.ui.questions.NodeNotePanel
import com.lessplain.ui.questions.NodeNotePopup
import com.lessplain.ui.questions.NodeNoteState
import com.lessplain.ui.questions.SelectedCodePreview
import java.awt.Component
import java.awt.Point
import java.awt.event.HierarchyEvent
import java.awt.event.HierarchyListener

/** 弹层属于当前组件；草稿由逻辑画布宿主保留，修订重建组件不会丢失。 */
internal class CanvasContentSession(
    private val service: UnderstandingService,
    private val project: Project,
    private val owner: Component,
    private val onDispose: () -> Unit,
    private val addNote: (CanvasNoteTarget, Component, Point) -> Unit,
    private val editNote: (CanvasNoteTarget, UnderstandingQuestion, Component, Point) -> Unit,
    private val drafts: CanvasContentDrafts,
) : AutoCloseable {
    private var editor: CanvasEditorPopup? = null
    private var editorKey: String? = null
    private var preview: NodeNotePopup? = null
    private val selection = ClickedNotePopup()
    private var target: CanvasNoteTarget? = null
    private var point = Point()
    private var disposed = false
    private var content = NodeNoteState()

    private data class Snapshot(
        val notes: List<UnderstandingQuestion>,
        val anchors: Map<String, SourceAnchor>,
        val pendingIds: Set<String>,
        val missingTargets: Set<String>,
        val checkedDrafts: Set<String>,
    )

    private var pendingIds = emptySet<String>()
    private var openWhenLoaded = false
    private var preparation: AutoCloseable? = null
    private var preparationGeneration = 0L
    private val loader = LatestBackgroundRead<Snapshot>(service::readBackground) { result ->
        result.onSuccess { loaded ->
            pendingIds = loaded.pendingIds
            if (drafts.removeNoteDrafts {
                    it.key in loaded.checkedDrafts && (it.key in loaded.missingTargets ||
                            (it.questionId.isNotEmpty() && it.questionId !in pendingIds))
                }) notifyDraftNodesChanged()
            content = NodeNoteState(
                notes = loaded.notes,
                anchors = loaded.anchors,
                drafts = target?.let { drafts.forTarget(it.record.id, it.id, it.isEdge) }
                    .orEmpty().map { NodeNoteDraft(it.questionId, it.text) },
            )
            editorKey?.takeUnless(::mayRetain)?.let { editor?.close() }
            if (openWhenLoaded) {
                openWhenLoaded = false; openLoadedPreview()
            } else if (content.notes.isEmpty() && content.drafts.isEmpty()) closePreview()
            else preview?.refresh(content)
        }.onFailure { showError(it.message) }
    }
    private val changed = service.onChanged { refresh() }
    private val visibility = HierarchyListener { event ->
        if (event.changeFlags and HierarchyEvent.SHOWING_CHANGED.toLong() != 0L && !owner.isShowing) {
            openWhenLoaded = false
            preparationGeneration++
            preparation?.close()
            closePreview(); editor?.close()
        }
    }

    init {
        (owner as? UnderstandingDiagram)?.overlays?.own(this); owner.addHierarchyListener(visibility)
    }

    fun show(request: CanvasNoteTarget, at: Point) {
        if (disposed) return
        val open = selection.click(request.record.id, request.key(""))
        closePreview(clearSelection = false)
        if (!open) {
            openWhenLoaded = false; return
        }
        editor?.close()
        target = request
        point = if (request.isEdge) Point(at) else (owner as? UnderstandingDiagram)?.notePopupAnchor(at) ?: Point(at)
        openWhenLoaded = true
        refresh()
    }

    private fun openLoadedPreview() {
        if (disposed || !owner.isShowing) return
        val source = target ?: return
        if (source.isEdge && content.notes.isEmpty() && content.drafts.isEmpty() && !service.readOnly) {
            closePreview()
            addNote(source, owner, point)
            return
        }
        if (preview == null) openPreview()
        preview?.requestFocus()
    }

    private fun openPreview() {
        if (disposed || preview != null || editor != null) return
        val source = target ?: return
        if (content.notes.isEmpty() && content.drafts.isEmpty()) return
        val generation = selection.generation
        val panel = NodeNotePanel(
            project, service.readOnly,
            add = { closePreview(); addNote(source, owner, point) },
            edit = { note -> closePreview(); editNote(source, note, owner, point) },
            continueDraft = { questionId ->
                closePreview()
                if (questionId.isEmpty()) addNote(source, owner, point)
                else content.notes.firstOrNull { it.id == questionId }?.let { editNote(source, it, owner, point) }
            },
            delete = { note ->
                service.readBackground({ service.repository.cancelPendingQuestion(note.id) }) { result ->
                    result.onSuccess {
                        if (drafts.remove(source.key(note.id))) notifyDraftNodesChanged()
                        service.notifyChanged()
                    }.onFailure { showError(it.message) }
                }
            },
        ).apply { refresh(content) }
        preview = NodeNotePopup(project, owner, point, panel, isEdge = source.isEdge,
            onClosed = { if (selection.close(generation)) preview = null }, canClose = ::mayDismissNotes)
    }

    private fun showError(message: String?) {
        content = content.copy(error = message)
        preview?.refresh(content)
    }

    fun onDraftNotesChanged(listener: (Set<Pair<String, String>>) -> Unit): AutoCloseable {
        if (disposed) {
            listener(emptySet())
            return AutoCloseable { }
        }
        return drafts.listen(listener)
    }

    /** 弹层的准备任务属于画布，切换或关闭画布不能在完成后再打开旧弹层。 */
    fun <T> prepare(read: () -> T, ready: (T) -> Unit) {
        if (disposed) return
        val request = ++preparationGeneration
        preparation?.close()
        preparation = service.readBackground(read) { result ->
            if (!disposed && request == preparationGeneration && owner.isShowing) {
                result.onSuccess(ready)
                    .onFailure { service.contentActions.notifyQuestionCopy(it.message ?: "无法读取内容", true) }
            }
        }
    }

    private fun refresh() {
        if (disposed) return
        val fixedTarget = target
        val fixedDrafts = drafts.noteDrafts()
        loader.request {
            val notes = fixedTarget?.let { source ->
                if (source.isEdge) service.repository.pendingQuestionsForEdge(source.record.id, source.id)
                else service.repository.pendingQuestionsForNode(source.record.id, source.id)
            }.orEmpty()
            val pending = notes.mapTo(mutableSetOf()) { it.id }
            fixedDrafts.filter { it.questionId.isNotEmpty() }.forEach { draft ->
                cancellationAwareResult { service.repository.getQuestion(draft.questionId) }.getOrNull()
                    ?.takeIf { it.status == "pending" }?.let { pending += it.id }
            }
            val graphs = fixedDrafts.map { it.recordId }.distinct().associateWith { id ->
                cancellationAwareResult { service.storage.loadRecord(id) }.getOrNull()?.graph
            }
            val missingTargets = fixedDrafts.filterNot { draft ->
                val graph = graphs[draft.recordId]
                if (draft.isEdge) graph?.edges?.any { it.id == draft.targetId } == true
                else graph?.nodes?.any { it.id == draft.targetId } == true
            }.mapTo(mutableSetOf()) { it.key }
            val anchors = fixedTarget?.takeUnless { it.isEdge }?.let { source ->
                notes.mapNotNull { note ->
                    nodeQuestionPresentation(service.repository, source.record.id, source.id, note).anchor?.let { note.id to it }
                }.toMap()
            }.orEmpty()
            Snapshot(notes, anchors, pending, missingTargets, fixedDrafts.mapTo(mutableSetOf()) { it.key })
        }
    }

    fun edit(
        key: String, title: String, initial: String, at: Point, multiline: Boolean,
        style: CanvasEditorStyle = CanvasEditorStyle.STANDARD,
        selectionPreview: SelectedCodePreview? = null, afterSave: () -> Unit = {}, save: (String) -> Unit
    ) {
        if (disposed) return
        editor?.close()
        val draft = drafts.open(key, initial)
        if (key.isNoteKey()) key.substringAfterLast(':').takeIf { it.isNotEmpty() }?.let { pendingIds += it }
        editorKey = key
        editor = CanvasEditorPopup(
            owner, at, style, title, draft, multiline,
            save = save, saveDispatch = service::readBackground, onSaved = {
                drafts.removeIfSame(key, draft)
                if (!disposed) notifyDraftNodesChanged()
                afterSave()
                service.notifyChanged()
            },
            selectionPreview = selectionPreview, onClosed = {
                val retained = !disposed && draft.retain && mayRetain(key)
                if (retained) drafts.retain(key, draft.text) else drafts.remove(key)
                editor = null
                editorKey = null
                if (key.isNoteKey() && !disposed) notifyDraftNodesChanged()
                if (!draft.retain) service.notifyChanged()
            })
    }

    private fun notifyDraftNodesChanged() {
        if (disposed) return
        drafts.notifyListeners()
    }

    /** 平台关闭弹层前，先让画布气泡完成自己的切换操作。 */
    private fun mayDismissNotes(): Boolean {
        val event = java.awt.EventQueue.getCurrentEvent() as? java.awt.event.MouseEvent ?: return true
        if (event.id != java.awt.event.MouseEvent.MOUSE_PRESSED || owner !is UnderstandingDiagram) return true
        val at =
            runCatching { javax.swing.SwingUtilities.convertPoint(event.component, event.point, owner) }.getOrNull()
                ?: return true
        return owner.noteActionAt(at) == null
    }

    private fun mayRetain(key: String): Boolean {
        val recordId = key.substringAfter(':').substringBefore(':')
        if (service.storage.record(recordId) == null) return false
        if (!key.isNoteKey()) return true
        val questionId = key.substringAfterLast(':')
        return questionId.isEmpty() || questionId in pendingIds
    }

    private fun closePreview(clearSelection: Boolean = true) {
        if (clearSelection) selection.close()
        val current = preview
        preview = null
        current?.close()
    }

    override fun close() {
        if (disposed) return
        closePreview(); editor?.close(); editor = null
        disposed = true
        owner.removeHierarchyListener(visibility)
        changed.close(); target = null
        loader.close()
        preparationGeneration++
        preparation?.close()
        onDispose()
    }
}

/** 画布上的节点和连线可以同名，但它们的草稿和待答问题各自归属。 */
internal data class CanvasNoteTarget(val record: UnderstandingRecord, val id: String, val isEdge: Boolean = false) {
    fun key(questionId: String) = noteKey(record.id, id, questionId, isEdge)
}

internal fun noteKey(recordId: String, targetId: String, questionId: String, isEdge: Boolean = false) =
    "${if (isEdge) "edge-note" else "note"}:$recordId:$targetId:$questionId"

private fun String.isNoteKey() = startsWith("note:") || startsWith("edge-note:")

internal data class CanvasNoteDraftEntry(
    val key: String,
    val recordId: String,
    val targetId: String,
    val questionId: String,
    val text: String,
    val isEdge: Boolean,
)

/** 画布草稿与仓库存储状态、已保存待答注释计数分开。 */
internal class CanvasContentDrafts {
    private val values = linkedMapOf<String, CanvasTextDraft>()
    private val listeners = linkedSetOf<(Set<Pair<String, String>>) -> Unit>()

    fun listen(listener: (Set<Pair<String, String>>) -> Unit): AutoCloseable {
        listeners += listener
        listener(nodeKeys())
        return AutoCloseable { listeners -= listener }
    }

    fun notifyListeners() {
        val nodes = nodeKeys()
        listeners.toList().forEach { it(nodes) }
    }

    fun text(key: String): String? = values[key]?.text
    fun open(key: String, initial: String): CanvasTextDraft = values.getOrPut(key) { CanvasTextDraft(initial) }
    fun removeIfSame(key: String, draft: CanvasTextDraft) {
        if (values[key] === draft) values.remove(key)
    }

    fun retain(key: String, text: String): Boolean {
        val previous = values[key]?.text
        if (key.isNoteKey() && text.isBlank()) values.remove(key)
        else values.getOrPut(key) { CanvasTextDraft(text) }.text = text
        return previous != values[key]?.text
    }

    fun remove(key: String): Boolean = values.remove(key) != null

    fun forTarget(recordId: String, targetId: String, isEdge: Boolean): List<CanvasNoteDraftEntry> = noteDrafts()
        .filter { it.recordId == recordId && it.targetId == targetId && it.isEdge == isEdge }

    fun nodeKeys(): Set<Pair<String, String>> = noteDrafts()
        .filterNot { it.isEdge }.mapTo(linkedSetOf()) { it.recordId to it.targetId }

    fun removeNoteDrafts(shouldRemove: (CanvasNoteDraftEntry) -> Boolean): Boolean {
        val keys = noteDrafts().filter(shouldRemove).map { it.key }
        keys.forEach { values.remove(it) }
        return keys.isNotEmpty()
    }

    fun clear() = values.clear()

    fun noteDrafts(): List<CanvasNoteDraftEntry> = values.entries.mapNotNull { (key, draft) ->
        val text = draft.text
        if (!draft.retain || text.isBlank() || !key.isNoteKey()) return@mapNotNull null
        val idStart = key.indexOf(':') + 1
        val firstSeparator = key.indexOf(':', idStart)
        val lastSeparator = key.lastIndexOf(':')
        if (firstSeparator <= idStart || lastSeparator <= firstSeparator + 1) return@mapNotNull null
        val recordId = key.substring(idStart, firstSeparator)
        val targetId = key.substring(firstSeparator + 1, lastSeparator)
        CanvasNoteDraftEntry(key, recordId, targetId, key.substring(lastSeparator + 1), text, key.startsWith("edge-note:"))
    }
}
