package com.lessplain.diagram.editor

import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.project.Project
import com.lessplain.diagram.UnderstandingVirtualFile
import com.lessplain.ide.UnderstandingService
import com.lessplain.model.UnderstandingRecord

/** 从工具窗口进入编辑器时，按当前层级恢复返回链。 */
internal fun openRecordInEditor(
    project: Project,
    record: UnderstandingRecord,
    questionNodeId: String? = null,
    replace: UnderstandingVirtualFile? = null,
    resetSourceNavigation: Boolean = false,
) {
    val service = project.getService(UnderstandingService::class.java)
    val file = service.editorFile(record, questionNodeId)
    if (file == replace) return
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
    openExistingEditor(project, file, replace, resetSourceNavigation)
}

/** 通过平台的编辑器导航入口打开虚拟文件。只有目标已打开才关闭原标签页。 */
internal fun openExistingEditor(
    project: Project,
    file: UnderstandingVirtualFile,
    replace: UnderstandingVirtualFile? = null,
    resetSourceNavigation: Boolean = false,
) {
    if (file == replace || !file.isValid || project.isDisposed) return
    val manager = FileEditorManager.getInstance(project)
    if (!OpenFileDescriptor(project, file).navigateInEditor(project, true) || !manager.isFileOpen(file)) return
    if (resetSourceNavigation) {
        (manager.getSelectedEditor(file) as? LoadingUnderstandingFileEditor)?.disableAutomaticSourceNavigation()
    }
    if (replace != null) manager.closeFile(replace)
}
