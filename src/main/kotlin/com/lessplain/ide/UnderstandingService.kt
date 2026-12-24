package com.lessplain.ide

import com.google.gson.Gson
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.PathManager
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.wm.ToolWindowManager
import com.lessplain.core.UnderstandingCore
import com.lessplain.core.background.BackgroundTasks
import com.lessplain.core.navigation.StaticExplorer
import com.lessplain.diagram.UnderstandingVirtualFile
import com.lessplain.diagram.editor.LoadingUnderstandingFileEditor
import com.lessplain.diagram.geometry.DiagramTextMetrics
import com.lessplain.diagram.layout.cache.ClusterLayoutSnapshots
import com.lessplain.diagram.layout.cache.PreparedClusterLayout
import com.lessplain.diagram.layout.cache.directionFor
import com.lessplain.ide.canvas.GraphLayerKey
import com.lessplain.ide.canvas.GraphViewStateStore
import com.lessplain.ide.canvas.MaterialDeletionConfirmation
import com.lessplain.ide.canvas.PanelCanvasRoute
import com.lessplain.ide.canvas.PanelCanvasSession
import com.lessplain.ide.canvas.PanelLocation
import com.lessplain.ide.canvas.PanelPage
import com.lessplain.ide.canvas.UnderstandingContentActions
import com.lessplain.ide.canvas.UnderstandingStorage
import com.lessplain.ide.results.PendingResult
import com.lessplain.ide.results.ResultInbox
import com.lessplain.ide.results.ResultNotifications
import com.lessplain.ide.results.loadResultLocation
import com.lessplain.ide.source.UnderstandingSelection
import com.lessplain.ide.source.anchor.captureEditorAnchor
import com.lessplain.ide.source.anchor.prepareGraphAnchors
import com.lessplain.model.UnderstandingContext
import com.lessplain.model.UnderstandingRecord
import com.lessplain.model.graph.sourceAnchor
import com.lessplain.storage.UnderstandingRepository
import com.lessplain.storage.records.deleteRootRecord
import com.lessplain.storage.search.GraphReferenceTarget
import com.lessplain.ui.questions.QuestionOriginWindow
import java.awt.datatransfer.StringSelection
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import javax.swing.SwingUtilities
import kotlinx.coroutines.CoroutineScope

class UnderstandingService(internal val project: Project, coroutineScope: CoroutineScope) : Disposable {
    private val log = Logger.getInstance(UnderstandingService::class.java)
    @Volatile
    private var disposed = false
    private val tasks = BackgroundTasks(coroutineScope) { action ->
        com.intellij.openapi.application.ApplicationManager.getApplication().invokeLater(action)
    }
    internal val storage = UnderstandingStorage(
        Path.of(requireNotNull(project.basePath)), tasks,
        ::notifyChanged, ::storageFailed
    )
    val repository: UnderstandingRepository get() = storage.repository
    val core: UnderstandingCore by lazy {
        UnderstandingCore(
            repository,
            prepareGraph = { prepareGraphAnchors(project, it) })
    }
    val readOnly: Boolean get() = storage.readOnly
    internal fun <T> readBackground(read: () -> T, completed: (Result<T>) -> Unit): AutoCloseable =
        tasks.dispatch(read, completed)

    internal fun isCurrent(record: UnderstandingRecord): Boolean =
        storage.record(record.id)?.revision == record.revision

    internal fun storageFailed(failure: Throwable, operation: String = "数据操作失败") {
        log.warn("Lessplain storage operation failed", failure)
        if (!disposed) contentActions.notifyQuestionCopy("$operation：${failure.message ?: "未知错误"}", true)
    }

    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    private val selectionListeners = CopyOnWriteArrayList<(String, String?) -> Unit>()
    private val editorFiles = mutableMapOf<String, UnderstandingVirtualFile>()
    internal val graphStates = GraphViewStateStore(project)
    private val selection = UnderstandingSelection(project, this, storage)
    internal val resultInbox = ResultInbox(project)
    internal var panelPage = PanelPage.HISTORY
    internal val panelSession = PanelCanvasSession(project)
    internal val historyFolders = com.lessplain.ide.canvas.HistoryFolderSettings(project)
    internal var panelRecordId by panelSession::recordId
    internal var panelFocusQuestionId by panelSession::focusQuestionId
    internal var panelAnswer by panelSession::answer
    private var previousLocation by panelSession::previousLocation
    internal val contentActions = UnderstandingContentActions(this, project)
    private val panelOrigins = lazy { QuestionOriginWindow(this, project) }
    private val editorOrigins = lazy { QuestionOriginWindow(this, project) }
    internal val panelQuestionOrigins: QuestionOriginWindow get() = panelOrigins.value
    internal val editorQuestionOrigins: QuestionOriginWindow get() = editorOrigins.value
    internal val confirmedWrites = com.lessplain.core.background.ConfirmedWrites { action ->
        com.intellij.openapi.application.ApplicationManager.getApplication().invokeLater { if (!disposed && !project.isDisposed) action() }
    }
    private val deletionConfirmation = MaterialDeletionConfirmation(project, ::deleteConfirmedRoot)
    private val notifications = ResultNotifications(project, resultInbox, ::showResult)

    init {
        storage.initialize()
        // 与材料加载并行解析中英文字体，避免首次直接打开画布才开始查找后备字体。
        readBackground({ DiagramTextMetrics.prepare() }) { result ->
            result.onFailure { log.debug("图表字体准备失败", it) }
        }
        val restoreGeneration = panelSession.navigationGeneration
        SwingUtilities.invokeLater {
            if (!disposed && !project.isDisposed) {
                if (restoreGeneration == panelSession.navigationGeneration) restorePanelCanvas()
                if (resultInbox.pending().any { !it.notified }) notifications.schedule()
            }
        }
    }

    /** 工具窗口导航状态独立于组件生命周期保留。 */
    internal var panelLayers by panelSession::layers
    internal var panelRootRecordId by panelSession::rootRecordId

    internal val canReturnToPrevious: Boolean get() = previousLocation != null
    internal val returnLabel: String
        get() = if (previousLocation?.page == PanelPage.CANVAS)
            "返回刚才的画布" else "返回刚才的页面"

    internal fun showHistory() {
        panelSession.beginNavigation()
        if (panelPage == PanelPage.HISTORY) return
        panelPage = PanelPage.HISTORY
        panelAnswer = null
        previousLocation = null
        notifyChanged()
    }

    internal fun showRoot(record: UnderstandingRecord, nodeId: String? = null) =
        showLocation(com.lessplain.ide.results.ResultLocation(record), nodeId)

    private fun showLocation(location: com.lessplain.ide.results.ResultLocation, nodeId: String?) {
        val record = location.record
        storage.remember(record)
        if (storage.record(record.id) == null) return
        panelSession.beginNavigation()
        panelRecordId = record.id
        panelSession.remember(PanelCanvasRoute(location.rootRecordId ?: record.id, location.layers))
        panelLayers = location.layers
        panelRootRecordId = location.rootRecordId
        panelFocusQuestionId = null
        panelAnswer = null
        previousLocation = null
        panelPage = PanelPage.CANVAS
        select(record, nodeId, navigateSource = false)
        resultInbox.pending().filter { it.recordId == record.id && it.questionId == null }
            .forEach { resultInbox.markViewed(it.key) }
        notifyChanged()
    }

    internal fun openGraphReference(target: GraphReferenceTarget, ready: (() -> Unit)? = null) {
        val request = panelSession.beginNavigation()
        readBackground({
            val record = repository.getRecord(target.recordId)
            require(target.nodeId == null || record.graph.nodes.any { it.id == target.nodeId }) { "图节点已不存在" }
            com.lessplain.ide.results.recordLocation(repository, record)
        }) { result ->
            if (request == panelSession.navigationGeneration) result.onSuccess { location ->
                showLocation(location, target.nodeId)
                val window = ToolWindowManager.getInstance(project).getToolWindow("Understanding")
                if (ready == null) window?.activate(null) else window?.show { ready() }
            }.onFailure { contentActions.notifyQuestionCopy(it.message ?: "无法打开图", true) }
        }
    }

    internal fun returnToPrevious() {
        panelSession.beginNavigation()
        val previous = previousLocation ?: return
        previousLocation = null
        panelAnswer = null
        panelRecordId = previous.recordId
        val page = previous.page
        panelPage = page
        panelLayers = previous.layers
        panelRootRecordId = previous.rootRecordId
        panelFocusQuestionId = previous.focusQuestionId
        if (page == PanelPage.CANVAS) previous.recordId?.let { panelSession.remember(PanelCanvasRoute(previous.rootRecordId ?: it, previous.layers)) }
        previous.recordId?.let { id ->
            storage.record(id)?.let {
                select(it, previous.nodeId, navigateSource = false)
            }
        }
        notifyChanged()
    }

    private val snapshots by lazy {
        ClusterLayoutSnapshots(java.nio.file.Path.of(PathManager.getSystemPath(), "lessplain", "layouts"))
    }
    internal val preparedLayout = PreparedClusterLayout { record, direction -> snapshots.layout(record, direction) }

    /** 只预排首页首张分组图或刚收到的分组图。 */
    internal fun prepareLayout(record: UnderstandingRecord?, width: Int = 0) {
        if (disposed || project.isDisposed || record == null || record.parentId != null || record.graph.clusters.isEmpty()) return
        val preference = graphStates.get(GraphLayerKey(record.id)).layoutPreference
        val prepare = preparedLayout.offer(record, preference.directionFor(width)) ?: return
        readBackground(prepare) { result -> result.onFailure { log.debug("图布局初始化失败", it) } }
    }

    /** 仅在工具提交结果后调用，重放请求 ID 保持同一结果键。 */
    fun resultSaved(
        recordId: String? = null,
        questionId: String? = null,
        answerId: String? = null,
        revision: Int? = null,
    ) {
        if (disposed || project.isDisposed) return
        val key = answerId?.let { "answer:$it" } ?: recordId?.let {
            if (revision != null && revision > 1) "record:$it:revision:$revision" else "record:$it"
        } ?: return
        // 结果已经提交，预热快照失败也必须保留待查看入口。
        recordId?.let { id -> com.lessplain.core.background.cancellationAwareResult { storage.loadRecord(id) }.onFailure(::storageFailed) }
        if (recordId != null && answerId == null) prepareLayout(storage.record(recordId))
        if (recordId != null && revision != null && revision > 1) {
            com.intellij.openapi.application.ApplicationManager.getApplication().invokeLater { if (!disposed) refreshOpenDiagrams(recordId) }
        }
        val isUpdate = (revision != null && revision > 1) || questionId != null || answerId != null ||
                recordId?.let { storage.record(it)?.parentId != null } == true
        registerResult(PendingResult(key, recordId, questionId, System.currentTimeMillis(), isUpdate = isUpdate))
    }

    internal fun registerResult(result: PendingResult) {
        if (disposed || project.isDisposed || !resultInbox.register(result)) return
        notifyChanged()
        notifications.schedule()
    }

    internal fun showResult(result: PendingResult) {
        val previous = previousLocation
            ?: PanelLocation(
                panelPage, panelRecordId, activeNodeId.takeIf { activeRecordId == panelRecordId }, panelLayers,
                panelRootRecordId, panelFocusQuestionId
            )
        val request = panelSession.beginNavigation()
        readBackground({ loadResultLocation(repository, result, openAnswer = true)?.also { storage.remember(it.record) } }) { loaded ->
            if (request != panelSession.navigationGeneration) return@readBackground
            loaded.onFailure { storageFailed(it, "结果无法打开") }.onSuccess { destination ->
                if (destination == null || storage.record(destination.record.id) == null) { contentActions.notifyQuestionCopy("该结果已失效，无法定位", true); return@onSuccess }
                panelRecordId = destination.record.id
                panelLayers = destination.layers
                panelRootRecordId = destination.rootRecordId
                panelFocusQuestionId = destination.questionId
                panelAnswer = destination.answer
                panelPage = PanelPage.CANVAS
                panelSession.remember(PanelCanvasRoute(destination.rootRecordId ?: destination.record.id, destination.layers))
                select(destination.record, destination.nodeId, navigateSource = false)
                previousLocation = previous
                resultInbox.markViewed(result.key)
                notifyChanged()
            }
        }
    }

    internal fun refreshSourceMarkers() = selection.refreshSourceMarkers()

    val activeRecordId: String? get() = selection.activeRecordId
    val activeNodeId: String? get() = selection.activeNodeId
    val sourceLocationMessage: String? get() = selection.sourceLocationMessage

    fun select(
        record: UnderstandingRecord,
        nodeId: String? = null,
        navigateSource: Boolean = true,
        staticPath: List<String>? = null,
        navigationState: com.lessplain.model.RouteNavigationState? = null,
        activateSource: Boolean = false,
    ) {
        panelSession.beginNavigation()
        selection.select(record, nodeId, navigateSource, staticPath, navigationState, activateSource)
    }

    internal fun selectDetail(
        source: com.lessplain.core.graph.SourceNode,
        detail: com.lessplain.model.NodeDetail,
        navigate: Boolean,
        controls: com.lessplain.ide.inlay.DetailControls? = null,
    ) {
        panelSession.beginNavigation()
        selection.select(source.record, source.nodeId, navigateSource = navigate, activateSource = true, detail = detail, controls = controls)
    }

    internal fun dismissDetail(detail: com.lessplain.model.NodeDetail, navigate: Boolean = false) =
        selection.dismissDetail(detail, navigate)

    internal fun selectionChanged(recordId: String, nodeId: String?) {
        selectionListeners.forEach { listener ->
            if (SwingUtilities.isEventDispatchThread()) listener(recordId, nodeId)
            else SwingUtilities.invokeLater {
                if (!disposed && listener in selectionListeners) listener(
                    recordId,
                    nodeId
                )
            }
        }
    }

    internal fun logSourceFailure(recordId: String, nodeId: String, failure: Throwable) {
        log.warn("Unable to navigate to source for $recordId/$nodeId", failure)
    }

    /** 在提问、复制或调用工具时冻结同一条细节。其他节点和新修订使用各自的主锚点。 */
    internal fun selectedAnchor(
        record: UnderstandingRecord,
        node: com.lessplain.model.GraphNode,
        target: UnderstandingSelection.CaptureTarget? = selection.captureTarget,
    ) = target?.takeIf { it.recordId == record.id && it.revision == record.revision && it.nodeId == node.id }
        ?.detail?.anchor ?: record.graph.sourceAnchor(node)

    fun captureCurrentContext(): UnderstandingContext {
        val target = selection.captureTarget
        val record = target?.let { repository.getRecord(it.recordId) }
        val node = record?.graph?.nodes?.firstOrNull { it.id == target.nodeId }
        val source = if (node != null) selectedAnchor(record, node, target) else captureEditorAnchor(project)
        val staticPath = record?.let {
            val browse = graphStates.get(GraphLayerKey(it.id)).browse ?: repository.getBrowseState(it.id)
            StaticExplorer(it.graph, browse?.staticPath.orEmpty(), browse?.nodeId, browse?.navigationState)
                .apply { node?.id?.let(::synchronizeNode) }.path
        }.orEmpty()
        val detail = target?.takeIf { it.revision == record?.revision && it.nodeId == node?.id }?.detail
        return core.captureContext(record?.id, node?.id, source, staticPath, detail?.context)
    }

    internal fun refreshOpenDiagrams(recordId: String) = uiRead {
        val manager = FileEditorManager.getInstance(project)
        storage.record(recordId)?.let { current ->
            editorFiles.values.filter { it.recordId == recordId }.forEach {
                it.update(current)
                manager.updateFilePresentation(it)
            }
        }
        manager.openFiles.filterIsInstance<UnderstandingVirtualFile>().forEach { file ->
            manager.getAllEditors(file).filterIsInstance<LoadingUnderstandingFileEditor>().forEach { it.refreshRecord(recordId) }
        }
    }

    internal fun deleteRoot(recordId: String, title: String) {
        if (!readOnly) deletionConfirmation.show(recordId, title)
    }

    private fun deleteConfirmedRoot(recordId: String) {
        check(!project.isDisposed && !readOnly) { "当前项目不可删除记录" }
        confirmedWrites.dispatch({ repository.deleteRootRecord(recordId) }) { result ->
            result.onFailure { storageFailed(it, "删除失败") }
                .onSuccess(::applyGraphDeletion)
        }
    }

    internal fun deleteFromTool(id: String, revision: Int) {
        val deleted = repository.deleteRootRecord(id, revision)
        com.lessplain.mcp.edt { if (!disposed && !project.isDisposed) applyGraphDeletion(deleted) }
    }

    private fun applyGraphDeletion(deleted: com.lessplain.storage.records.DeletedUnderstanding) {
        preparedLayout.clear(deleted.recordIds)
        storage.remove(deleted.recordIds)
        resultInbox.removeDeleted(deleted.recordIds, deleted.questionIds)
        editorFiles.entries.removeIf { (_, file) ->
            if (file.recordId !in deleted.recordIds) false else {
                FileEditorManager.getInstance(project).closeFile(file)
                true
            }
        }
        panelSession.removeDeleted(deleted.recordIds)
        historyFolders.assign(deleted.recordIds, null)
        if (panelOrigins.isInitialized()) panelOrigins.value.removeDeleted(deleted.recordIds)
        if (editorOrigins.isInitialized()) editorOrigins.value.removeDeleted(deleted.recordIds)
        if (activeRecordId in deleted.recordIds || selection.captureTarget?.recordId in deleted.recordIds) selection.reset()
        if (panelRecordId in deleted.recordIds || panelRootRecordId in deleted.recordIds || panelLayers.any { it.recordId in deleted.recordIds }) {
            panelRecordId = null
            panelLayers = emptyList()
            panelRootRecordId = null
            panelFocusQuestionId = null
            panelPage = PanelPage.HISTORY
            selection.clear()
        }
        previousLocation?.let { previous ->
            if (previous.recordId in deleted.recordIds || previous.rootRecordId in deleted.recordIds || previous.layers.any { it.recordId in deleted.recordIds }) previousLocation = null
        }
        notifyChanged()
    }

    private fun restorePanelCanvas() {
        val route = panelSession.load() ?: return
        if (panelRecordId != null || disposed) return
        val request = panelSession.navigationGeneration
        readBackground({ com.lessplain.ide.canvas.recoverPanelCanvas(repository, route).onEach { record ->
            storage.remember(record); storage.rememberBrowse(record.id, storage.loadBrowse(record.id))
        } }) { result ->
            if (request != panelSession.navigationGeneration || disposed || panelRecordId != null) return@readBackground
            result.onSuccess { records ->
                if (records.any { storage.record(it.id) == null }) return@onSuccess
                val displayed = records.last()
                panelRecordId = displayed.id
                panelLayers = route.layers.take(records.size - 1)
                if (panelLayers != route.layers) {
                    panelSession.remember(route.copy(layers = panelLayers))
                    contentActions.notifyQuestionCopy("部分下层已失效，已返回上一级可用画布", true)
                }
                panelRootRecordId = route.rootId.takeIf { panelLayers.isNotEmpty() }
                panelPage = PanelPage.CANVAS
                select(displayed, navigateSource = false)
                notifyChanged()
            }.onFailure {
                // 上次打开的图或追问已失效。只清理恢复指针，保留历史记录和源码状态。
                if (it is com.lessplain.ide.canvas.ExpiredCanvasRoute) {
                    panelSession.clear()
                    showHistory()
                } else storageFailed(it, "上次画布无法恢复，可从历史记录重新打开")
            }
        }
    }

    /** 复制节点的固定来源 token，不创建空问题。 */
    fun copyNodeContext(record: UnderstandingRecord, nodeId: String, copied: () -> Unit = {}): AutoCloseable {
        val node = record.graph.nodes.firstOrNull { it.id == nodeId }
            ?: throw IllegalArgumentException("节点不属于理解记录")
        val anchor = selectedAnchor(record, node)
        val browse = graphStates.get(GraphLayerKey(record.id)).browse ?: storage.browse(record.id)
        val route = StaticExplorer(record.graph, browse?.staticPath.orEmpty(), browse?.nodeId, browse?.navigationState)
        route.synchronizeNode(nodeId)
        val path = route.path.toList()
        return readBackground({ core.captureContext(record.id, nodeId, anchor, path) }) { result ->
            result.onFailure(::storageFailed).onSuccess { context ->
                val payload = Gson().toJson(
                    mapOf(
                        "contextId" to context.token,
                        "recordId" to record.id,
                        "nodeId" to nodeId,
                        "nodeLabel" to node.label,
                    )
                )
                CopyPasteManager.getInstance().setContents(StringSelection(payload))
                copied()
            }
        }
    }

    fun onChanged(listener: () -> Unit): AutoCloseable {
        listeners += listener
        return AutoCloseable { listeners -= listener }
    }

    fun onSelectionChanged(listener: (String, String?) -> Unit): AutoCloseable {
        selectionListeners += listener
        return AutoCloseable { selectionListeners -= listener }
    }

    fun editorFile(record: UnderstandingRecord, questionNodeId: String? = null): UnderstandingVirtualFile =
        editorFiles.getOrPut("${record.id}:${questionNodeId.orEmpty()}") {
            UnderstandingVirtualFile(record, questionNodeId)
        }.also { it.update(record) }

    fun notifyChanged() {
        if (disposed) return
        listeners.forEach { listener ->
            com.intellij.openapi.application.ApplicationManager.getApplication().invokeLater {
                if (!disposed && listener in listeners) listener()
            }
        }
    }

    override fun dispose() {
        disposed = true
        preparedLayout.clear()
        selection.close()
        if (panelOrigins.isInitialized()) panelOrigins.value.close()
        if (editorOrigins.isInitialized()) editorOrigins.value.close()
        confirmedWrites.close()
        tasks.close()
        deletionConfirmation.close()
        contentActions.close()
        notifications.close()
        listeners.clear()
        selectionListeners.clear()
        storage.close()
    }
}
