package com.lessplain.tutorial.editor

import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.wm.ToolWindowManager
import com.lessplain.ide.UnderstandingService
import com.lessplain.storage.TutorialReferenceTarget
import com.lessplain.tutorial.TutorialFileEditor
import com.lessplain.tutorial.TutorialProblem
import com.lessplain.tutorial.TutorialReadingState
import com.lessplain.tutorial.TutorialService
import com.lessplain.tutorial.TutorialVirtualFile
import com.lessplain.tutorial.catalog.CatalogItem
import com.lessplain.tutorial.edt
import com.lessplain.tutorial.markdown.TutorialStep
import com.lessplain.tutorial.markdown.tutorialReadingSteps
import com.lessplain.tutorial.tutorialRequire

internal interface TutorialPanelHost {
    fun showTutorial(id: String, reading: TutorialReadingState?): TutorialEditorView
    fun currentTutorial(id: String): TutorialEditorView?
    fun revealReference(target: TutorialReferenceTarget)
    fun continueIn(item: CatalogItem, delta: Int)
    fun releaseTutorial(id: String)
}

/** 所有教程入口共用宿主决策；先建立目标视图，再释放原视图，Document 始终由服务持有。 */
internal class TutorialNavigation(private val service: TutorialService) {
    private val graphs get() = service.project.getService(UnderstandingService::class.java)
    private val manager get() = FileEditorManager.getInstance(service.project)
    private var host: TutorialPanelHost? = null

    fun attach(panel: TutorialPanelHost): AutoCloseable {
        check(host == null) { "教程工具窗口已连接" }
        host = panel
        return AutoCloseable { if (host === panel) host = null }
    }


    fun showCatalog() = edt { graphs.showTutorialPage() }

    fun continueIn(item: CatalogItem, delta: Int) = edt {
        available(requireNotNull(item.tutorialId))
        panel().continueIn(item, delta)
    }

    fun revealReference(target: TutorialReferenceTarget) = edt {
        panel().revealReference(target)
        ToolWindowManager.getInstance(service.project).getToolWindow("Understanding")?.activate(null)
    }

    fun openResult(result: com.lessplain.ide.results.PendingResult) = edt {
        val id = requireNotNull(result.tutorialId)
        available(id)
        val unread = graphs.resultInbox.pending().firstOrNull { it.key == result.key } ?: result
        val annotation = result.annotationId?.let(service.store::annotation)
        val points = tutorialReadingSteps(service.document(id).text, service.store.annotations(id))
        val point = points.firstOrNull { it.answerId != null && it.answerId == result.annotationId }
            ?: points.firstOrNull { it.id in unread.unreadTutorialRows() }
        openDetail(id, point)
        if (annotation != null && point?.answerId != annotation.id) currentView(id)?.openStepQuestion(annotation)
        if (unread.unreadStepIds == null || (point == null && !unread.unreadFile)) {
            graphs.resultInbox.markViewed(result.key)
            graphs.notifyChanged()
        }
    }

    private fun currentView(id: String): TutorialEditorView? {
        val file = editorFile(id)
        return if (file != null) manager.getAllEditors(file).filterIsInstance<TutorialFileEditor>().firstOrNull()?.view
        else host?.currentTutorial(id)
    }

    /** 从目录进入正文细读，始终使用既有编辑、分栏和预览布局。 */
    fun openDetail(id: String, point: TutorialStep?) = edt {
        openInPanel(id, markFile = point == null)
        currentView(id)?.showDetail(point)
        if (point != null) markViewed(id, point.answerId, point.id)
    }

    internal fun markViewed(id: String, answerId: String? = null, stepId: String? = null) {
        if (graphs.resultInbox.markTutorialViewed(id, answerId, stepId)) graphs.notifyChanged()
    }

    fun openInPanel(id: String, markFile: Boolean = true): Unit = edt {
        available(id)
        if (editorFile(id) != null) {
            openInEditor(id, markFile)
        } else {
            val view = panel().showTutorial(id, null)
            view.enterStep()
            if (markFile) markViewed(id)
        }
    }

    fun openInEditor(id: String, markFile: Boolean = true): Array<com.intellij.openapi.fileEditor.FileEditor> = edt {
        available(id)
        val existing = editorFile(id)
        if (existing != null) {
            return@edt manager.openFile(existing, true).also { if (markFile) markViewed(id) }
        }
        val source = host?.currentTutorial(id)
        val file = service.editorFile(id).apply { reading = source?.captureReading() }
        try {
            val editors = manager.openFile(file, true)
            val opened = editors.filterIsInstance<TutorialFileEditor>().firstOrNull()
                ?: throw TutorialProblem("OPEN_FAILED", "id", "教程编辑器未能打开")
            if (source != null) {
                host?.releaseTutorial(id)
                graphs.showTutorialPage()
            } else opened.view.enterStep()
            if (markFile) markViewed(id)
            editors
        } catch (failure: Exception) {
            if (manager.isFileOpen(file)) manager.closeFile(file)
            throw failure
        } finally { file.reading = null }
    }

    fun moveToPanel(id: String) = edt {
        available(id)
        val file = editorFile(id) ?: return@edt
        val source = manager.getAllEditors(file).filterIsInstance<TutorialFileEditor>().firstOrNull()
            ?: throw TutorialProblem("OPEN_FAILED", "id", "教程编辑器不可用")
        panel().showTutorial(id, source.view.captureReading())
        manager.closeFile(file)
        ToolWindowManager.getInstance(service.project).getToolWindow("Understanding")?.activate(null)
    }


    private fun editorFile(id: String) = manager.openFiles.filterIsInstance<TutorialVirtualFile>().firstOrNull { it.tutorialId == id }

    private fun available(id: String) {
        tutorialRequire(!service.store.isUnavailable(id), "DELETED", "id", "教程已删除或正在删除")
        service.store.record(id)
    }

    private fun panel(): TutorialPanelHost {
        if (host == null) {
            // 获取内容管理器会完成工具窗口的延迟装配；不需要启动 IDE 或额外创建窗口。
            ToolWindowManager.getInstance(service.project).getToolWindow("Understanding")?.contentManager
        }
        return host ?: throw TutorialProblem("OPEN_FAILED", "id", "教程工具窗口尚未就绪")
    }
}
