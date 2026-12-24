package com.lessplain.diagram

import com.intellij.openapi.fileEditor.*
import com.intellij.openapi.fileTypes.PlainTextFileType
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.LightVirtualFile
import com.lessplain.diagram.editor.LoadingUnderstandingFileEditor
import com.lessplain.ide.UnderstandingService
import com.lessplain.model.UnderstandingRecord

/** 标签页身份独立于记录版本；修订只更新展示元数据，不切断返回层级。 */
class UnderstandingVirtualFile(record: UnderstandingRecord, val questionNodeId: String? = null) :
    LightVirtualFile(understandingFileName(record, questionNodeId), PlainTextFileType.INSTANCE, "") {
    val recordId: String = record.id
    var revision: Int = record.revision
        private set
    var fullTitle: String = fullTitle(record)
        private set
    var parentFile: UnderstandingVirtualFile? = null

    var tabTitle: String = understandingTabTitle(record, questionNodeId)
        private set

    internal fun update(record: UnderstandingRecord) {
        require(record.id == recordId)
        if (record.revision < revision) return
        revision = record.revision
        fullTitle = fullTitle(record)
        tabTitle = understandingTabTitle(record, questionNodeId)
        val title = understandingFileName(record, questionNodeId)
        if (name != title) rename(this, title)
    }

    private fun fullTitle(record: UnderstandingRecord): String = if (questionNodeId == null) record.displayTitle ?: record.question else {
        val node = record.graph.nodes.firstOrNull { it.id == questionNodeId }?.label ?: "节点"
        "${record.displayTitle ?: record.question} / $node 的追问"
    }
}

private fun understandingFileName(record: UnderstandingRecord, nodeId: String?): String {
    val title = if (nodeId == null) record.displayTitle ?: record.question else {
        val node = record.graph.nodes.firstOrNull { it.id == nodeId }?.label ?: "节点"
        "${record.displayTitle ?: record.question} / $node 的追问"
    }
    return title.replace(Regex("\\s+"), " ").trim().replace('/', '／').replace('\\', '＼')
}

internal fun understandingTabTitle(record: UnderstandingRecord, questionNodeId: String?): String {
    val title = (questionNodeId?.let { id -> record.graph.nodes.firstOrNull { it.id == id }?.label }
        ?: record.displayTitle ?: record.question).replace(Regex("\\s+"), " ").trim()
    val limit = 12
    val count = title.codePointCount(0, title.length)
    val short = if (count > limit) title.substring(0, title.offsetByCodePoints(0, limit)) + "…" else title
    return short
}

class UnderstandingFileEditorProvider : FileEditorProvider, DumbAware {
    override fun accept(project: Project, file: VirtualFile): Boolean = file is UnderstandingVirtualFile

    override fun createEditor(project: Project, file: VirtualFile): FileEditor =
        LoadingUnderstandingFileEditor(project, file as UnderstandingVirtualFile)

    override fun getEditorTypeId(): String = "lessplain-diagram"
    override fun getPolicy(): FileEditorPolicy = FileEditorPolicy.HIDE_DEFAULT_EDITOR
}

internal fun openRecordInEditor(
    project: Project,
    record: UnderstandingRecord,
    questionNodeId: String? = null,
    replace: UnderstandingVirtualFile? = null,
    resetSourceNavigation: Boolean = false,
) {
    val file = project.getService(UnderstandingService::class.java).editorFile(record, questionNodeId)
    if (file == replace) return
    val service = project.getService(UnderstandingService::class.java)
    val hierarchyParent = if (replace == null && (questionNodeId != null || record.expandFrom != null)) {
        val chain = mutableListOf<UnderstandingVirtualFile>()
        service.panelRootRecordId?.let { id ->
            service.storage.record(id)?.let { chain += service.editorFile(it) }
        }
        service.panelLayers.forEach { layer ->
            val source = service.storage.record(layer.recordId)
            if (source != null) {
                val child = service.editorFile(source, layer.nodeId)
                child.parentFile = chain.lastOrNull()
                chain += child
            }
        }
        chain.dropLast(1).lastOrNull()
    } else null
    file.parentFile = replace ?: hierarchyParent
    openExistingEditor(project, file, resetSourceNavigation)
    if (replace != null) FileEditorManager.getInstance(project).closeFile(replace)
}

internal fun openExistingEditor(
    project: Project,
    file: UnderstandingVirtualFile,
    resetSourceNavigation: Boolean = false,
) {
    val editors = FileEditorManager.getInstance(project).openFile(file, true)
    if (resetSourceNavigation) editors.filterIsInstance<LoadingUnderstandingFileEditor>().forEach {
        it.disableAutomaticSourceNavigation()
    }
}
