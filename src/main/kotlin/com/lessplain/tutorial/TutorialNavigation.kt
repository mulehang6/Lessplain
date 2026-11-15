package com.lessplain.tutorial

import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.wm.ToolWindowManager
import com.lessplain.ide.PanelLocation
import com.lessplain.ide.UnderstandingService

/** 返回目标属于本次阅读会话；从目录激活已有 Tab 不会改写它的来源。 */
internal data class TutorialOrigin(val graph: PanelLocation? = null) {
    val backLabel get() = if (graph == null) "返回目录" else "返回理解图"
}

internal interface TutorialPanelHost {
    fun showTutorial(id: String, origin: TutorialOrigin, reading: TutorialReadingState?): TutorialEditorView
    fun currentTutorial(id: String): TutorialEditorView?
    fun releaseTutorial(id: String)
}

/** 所有教程入口共用宿主决策；先建立目标视图，再释放原视图，Document 始终由服务持有。 */
internal class TutorialNavigation(private val service: TutorialService) {
    private val graphs get() = service.project.getService(UnderstandingService::class.java)
    private val manager get() = FileEditorManager.getInstance(service.project)
    private val origins = mutableMapOf<String, TutorialOrigin>()
    private var host: TutorialPanelHost? = null

    fun attach(panel: TutorialPanelHost): AutoCloseable {
        check(host == null) { "教程工具窗口已连接" }
        host = panel
        return AutoCloseable { if (host === panel) host = null }
    }

    fun origin(id: String) = origins[id] ?: TutorialOrigin()

    fun showCatalog() = edt { graphs.showTutorialPage() }

    /** 从目录进入正文细读，始终使用既有编辑、分栏和预览布局。 */
    fun openDetail(id: String, point: TutorialStep?) = edt {
        openInPanel(id)
        val file = editorFile(id)
        val view = if (file != null) manager.getAllEditors(file).filterIsInstance<TutorialFileEditor>().firstOrNull()?.view else host?.currentTutorial(id)
        view?.let {
            if (it.mode == TutorialDisplayMode.STEPS) it.display(TutorialDisplayMode.PREVIEW)
            point?.let { target ->
                it.steps.select(target.id)
                it.detailAnswerId = target.answerId
                it.preview.supplementalMarkdown = target.answerId?.let { answer -> service.store.annotation(answer).answer }
                it.preview.refresh()
                it.editor.caretModel.moveToOffset(target.start)
                it.preview.followSource(if (target.answerId == null) target.start else 0)
            }
        }
    }

    fun openInPanel(id: String, origin: TutorialOrigin = TutorialOrigin()): Unit = edt {
        available(id)
        if (editorFile(id) != null) {
            openInEditor(id)
        } else {
            val view = panel().showTutorial(id, origin, null)
            origins[id] = origin
            view.enterStep()
        }
    }

    fun openInEditor(id: String): Array<com.intellij.openapi.fileEditor.FileEditor> = edt {
        available(id)
        val existing = editorFile(id)
        if (existing != null) {
            return@edt manager.openFile(existing, true)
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
        panel().showTutorial(id, origin(id), source.view.captureReading())
        manager.closeFile(file)
        ToolWindowManager.getInstance(service.project).getToolWindow("Understanding")?.activate(null)
    }

    fun forget(id: String) { origins.remove(id) }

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
