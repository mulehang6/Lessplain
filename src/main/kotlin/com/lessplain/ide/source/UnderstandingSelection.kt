package com.lessplain.ide.source

import com.intellij.openapi.project.Project
import com.intellij.openapi.wm.ToolWindowManager
import com.lessplain.core.background.cancellationAwareResult
import com.lessplain.core.navigation.StaticExplorer
import com.lessplain.ide.UnderstandingService
import com.lessplain.ide.canvas.GraphLayerKey
import com.lessplain.ide.canvas.UnderstandingStorage
import com.lessplain.ide.inlay.DetailControls
import com.lessplain.ide.inlay.SourceInlayNavigation
import com.lessplain.ide.inlay.SourceInsightMarker
import com.lessplain.ide.source.question.SourceNodeBinding
import com.lessplain.model.BrowseState
import com.lessplain.model.UnderstandingRecord
import com.lessplain.model.graph.sourceAnchor
import com.lessplain.model.nodeDetails
import javax.swing.SwingUtilities

/** 活动选择、后台定位和源码提示共享一个生命周期，Service 只负责装配和跨视图入口。 */
internal class UnderstandingSelection(
    private val project: Project,
    private val service: UnderstandingService,
    private val storage: UnderstandingStorage,
) : AutoCloseable {
    private var disposed = false
    private val sourceSelection = SourceSelectionController(project, service)
    private var selectionGeneration = 0L
    private var selectionRead: AutoCloseable? = null
    private val diff = SemanticDiffNavigation(service)
    private val sourceHints = SourceInsightMarker(project, service)
    private val sourceScrollAnimation = SourceScrollAnimation()
    private val graphStates = service.graphStates
    private val sourceNavigation = SourceGraphNavigation(
        repository = SourceNavigationData(
            { id -> requireNotNull(storage.record(id)) { "记录快照不存在" } },
            storage::browse, storage::saveBrowse, { service.readOnly },
        ),
        graphStates = graphStates,
        isSelected = { recordId, nodeId -> activeRecordId == recordId && activeNodeId == nodeId },
        selectNode = { record, nodeId -> select(record, nodeId) },
        showGraph = { record, ready ->
            if (record.expandFrom != null) {
                service.openGraphReference(com.lessplain.storage.search.GraphReferenceTarget(record.id, activeNodeId), ready)
            } else {
                service.showRoot(record)
                ToolWindowManager.getInstance(project).getToolWindow("Understanding")?.show {
                    if (!project.isDisposed) ready()
                }
            }
        },
    )

    @Volatile
    var activeRecordId: String? = null
        private set

    @Volatile
    var activeNodeId: String? = null
        private set

    data class CaptureTarget(
        val recordId: String, val nodeId: String?, val revision: Int,
        val detail: com.lessplain.model.NodeDetail? = null,
    )

    /** MCP 可以在浏览状态从磁盘返回前发起提问。一次性发布图和节点，避免沿用上次选择。 */
    @Volatile
    var captureTarget: CaptureTarget? = null
        private set

    private var activeRecordRevision: Int? = null
    private var activeStaticPath: List<String>? = null

    @Volatile
    var sourceLocationMessage: String? = null
        private set

    /** 只撤销发起这次阅读的画布，避免旧窗口关闭时清掉别处新打开的讲解。 */
    fun dismissDetail(origin: com.lessplain.model.NodeDetail, navigate: Boolean) {
        val target = captureTarget?.takeIf { it.detail === origin } ?: return
        val record = storage.record(target.recordId) ?: return
        select(record, target.nodeId, navigateSource = navigate)
    }

    fun select(
        record: UnderstandingRecord,
        nodeId: String? = null,
        navigateSource: Boolean = true,
        staticPath: List<String>? = null,
        navigationState: com.lessplain.model.RouteNavigationState? = null,
        activateSource: Boolean = false,
        detail: com.lessplain.model.NodeDetail? = null,
        controls: DetailControls? = null,
    ) {
        if (disposed || project.isDisposed) return
        val request = ++selectionGeneration
        selectionRead?.close()
        selectionRead = null
        storage.remember(record)
        val current = storage.record(record.id) ?: return
        if (current.revision != record.revision) {
            select(current, nodeId, navigateSource, staticPath, navigationState, activateSource)
            return
        }
        val readingChanged = detail != null || captureTarget?.detail != null
        if (readingChanged) clear()
        captureTarget = CaptureTarget(record.id, nodeId, record.revision, detail)
        if (storage.browse(record.id) == null) {
            clear()
            selectionRead = service.readBackground({ storage.loadBrowse(record.id) }) { result ->
                if (request == selectionGeneration) result.onSuccess { browse ->
                    storage.rememberBrowse(record.id, browse)
                    applySelection(record, nodeId, navigateSource, staticPath, navigationState, activateSource, detail, controls, readingChanged)
                }.onFailure {
                    captureTarget = activeRecordId?.let { id -> CaptureTarget(id, activeNodeId, activeRecordRevision ?: 0) }
                    service.storageFailed(it)
                }
            }
        } else applySelection(record, nodeId, navigateSource, staticPath, navigationState, activateSource, detail, controls, readingChanged)
    }

    private fun applySelection(
        record: UnderstandingRecord,
        nodeId: String?,
        navigateSource: Boolean,
        staticPath: List<String>?,
        navigationState: com.lessplain.model.RouteNavigationState?,
        activateSource: Boolean,
        detail: com.lessplain.model.NodeDetail?,
        controls: DetailControls?,
        readingChanged: Boolean,
    ) {
        val recordChanged = activeRecordId != record.id
        val previousNodeId = activeNodeId
        val previousRevision = activeRecordRevision
        val previousStaticPath = activeStaticPath
        val key = GraphLayerKey(record.id)
        val graphBrowse = graphStates.get(key).browse
        val repositoryBrowse = storage.browse(record.id)
        val previousBrowse = graphBrowse?.takeIf { it.nodeId != null || it.staticPath.isNotEmpty() }
            ?: repositoryBrowse ?: graphBrowse
        val restored = nodeId ?: graphBrowse?.nodeId ?: repositoryBrowse?.nodeId
        val validNode = restored?.takeIf { id -> record.graph.nodes.any { it.id == id } }
        val explorer = if (staticPath != null && validNode != null) {
            StaticExplorer(record.graph, staticPath, validNode, navigationState)
        } else {
            StaticExplorer(
                record.graph, previousBrowse?.staticPath.orEmpty(), previousBrowse?.nodeId,
                previousBrowse?.navigationState
            )
        }
        if (validNode != null) {
            if (staticPath == null) explorer.synchronizeNode(validNode)
        } else if (nodeId != null || previousBrowse?.nodeId != null) {
            explorer.restorePath(emptyList(), null)
        }
        val selectedPath = explorer.path
        val selectedNavigation = explorer.navigationState
        val browseChanged =
            previousBrowse?.nodeId != validNode || previousBrowse?.staticPath.orEmpty() != selectedPath ||
                    previousBrowse?.navigationState != selectedNavigation
        val selectionChanged = recordChanged || previousNodeId != validNode || previousRevision != record.revision ||
                (activeRecordId == record.id && previousStaticPath != selectedPath)

        if (nodeId != null || browseChanged) {
            graphStates.update(key) { state ->
                val browse = state.browse ?: repositoryBrowse ?: BrowseState(record.id)
                state.copy(
                    browse = browse.copy(
                        nodeId = validNode,
                        staticPath = selectedPath,
                        navigationState = selectedNavigation
                    )
                )
            }
        }
        // 同一节点内翻步、换主题只影响本次阅读，路线不变时无需重复落盘。
        if (!service.readOnly && (repositoryBrowse?.nodeId != validNode ||
                    repositoryBrowse?.staticPath.orEmpty() != selectedPath || repositoryBrowse?.navigationState != selectedNavigation)
        ) {
            storage.saveBrowse(
                (repositoryBrowse ?: BrowseState(record.id)).copy(
                    nodeId = validNode,
                    staticPath = selectedPath,
                    navigationState = selectedNavigation,
                )
            )
        }

        val selectionUnchanged = !selectionChanged
        activeRecordId = record.id
        activeNodeId = validNode
        captureTarget = CaptureTarget(record.id, validNode, record.revision, detail)
        activeRecordRevision = record.revision
        activeStaticPath = selectedPath
        val clearMessage = sourceLocationMessage != null && (selectionChanged || readingChanged)
        if (clearMessage) sourceLocationMessage = null
        if (recordChanged || previousStaticPath != selectedPath || clearMessage) service.notifyChanged()
        if (selectionChanged) {
            clear()
            sourceNavigation.cancelChoices()
            service.selectionChanged(record.id, validNode)
        }
        if (!readingChanged && selectionUnchanged && sourceLocationMessage == null && !(activateSource && navigateSource)) return
        if (validNode != null) {
            val node = record.graph.nodes.first { it.id == validNode }
            if (node.kind == "concept") {
                clear()
                return
            }
            val anchor = detail?.anchor ?: record.graph.sourceAnchor(node)
            if (anchor == null) {
                sourceLocationMessage = "当前节点没有源码证据"
                SwingUtilities.invokeLater {
                    if (activeRecordId == record.id && activeNodeId == validNode && activeRecordRevision == record.revision) {
                        sourceScrollAnimation.cancel()
                        sourceHints.clear()
                    }
                }
                service.notifyChanged()
            } else {
                fun valid() = !disposed && !project.isDisposed && service.isCurrent(record) &&
                    activeRecordId == record.id && activeNodeId == validNode && activeRecordRevision == record.revision &&
                    captureTarget?.detail === detail
                fun completed(applied: Result<String?>) {
                    val previousMessage = sourceLocationMessage
                    applied.onSuccess { sourceLocationMessage = it }
                        .onFailure { failure ->
                            service.logSourceFailure(record.id, validNode, failure)
                            sourceLocationMessage = "源码定位失败：${failure.message ?: "未知错误"}"
                        }
                    if (sourceLocationMessage != previousMessage) service.notifyChanged()
                }
                val explorer = sourceNavigation.explorer(record, validNode)
                val pages = if (detail == null) record.graph.nodeDetails(validNode)[validNode] else null
                val navigation = SourceInlayNavigation(
                    enterDetail = pages?.let { topics -> {
                        if (!disposed && service.isCurrent(record) && activeRecordId == record.id && activeNodeId == validNode) {
                            sourceNavigation.cancelChoices(record.id, validNode)
                            if (!graphStates.navigationSessions.enterDetail(record.id, validNode)) {
                                readInEditor(record, validNode, topics)
                            }
                        }
                    } },
                    canPrevious = explorer.canPrevious,
                    canNext = explorer.canNext,
                    previous = { sourceNavigation.previous(record.id, validNode) },
                    next = { sourceNavigation.next(record.id, validNode) },
                    cancelChoices = { sourceNavigation.cancelChoices(record.id, validNode) },
                    evidenceChanged = {
                        if (activeRecordId == record.id && activeNodeId == validNode && activeRecordRevision == record.revision) {
                            sourceHints.clear()
                            sourceLocationMessage = "原片段已变化"
                            service.notifyChanged()
                        }
                    },
                )
                val binding = SourceNodeBinding(record.id, record.revision, validNode, node.label, selectedPath.toList())
                val reading = detail?.let { step ->
                    com.lessplain.ide.inlay.DetailReading(step, controls, if (service.readOnly) null else { editor, button ->
                        service.contentActions.sourceQuestions.show(
                            editor, binding.copy(detail = step.context), step.anchor, button,
                        )
                    })
                }
                val navigate = navigateSource && nodeId != null
                val basis = record.basis
                if (basis?.kind == "comparison") {
                    val hint = SourceHint(anchor, detail?.title ?: node.label, navigation, binding, reading)
                    diff.request(basis, hint, navigate, ::valid, ::completed)
                    return
                }
                sourceSelection.request(anchor, valid = ::valid) { result ->
                    val applied = result.fold(onSuccess = { resolution -> cancellationAwareResult {
                        val located = sourceHints.show(
                            anchor, resolution, detail?.title ?: node.label, navigation,
                            binding, reading,
                        )
                        if (navigate && located?.offset != null) {
                            navigateToSource(project, anchor, sourceScrollAnimation, located, resolution.file, requestFocus = detail == null)
                            sourceHints.refreshOpenEditors()
                        }
                        sourceEvidenceMessage(located)
                    } }, onFailure = { Result.failure(it) })
                    completed(applied)
                }
            }
        } else {
            SwingUtilities.invokeLater {
                if (activeNodeId == null) {
                    sourceScrollAnimation.cancel()
                    sourceHints.clear()
                }
            }
        }
    }

    /** 图窗口隐藏时也可以阅读，按主题记住步骤，不强制打开窗口或改变图历史。 */
    private fun readInEditor(record: UnderstandingRecord, nodeId: String, pages: List<com.lessplain.model.DetailPage>) {
        val positions = IntArray(pages.size)
        fun read(topic: Int, index: Int) {
            val step = pages.getOrNull(topic)?.steps?.getOrNull(index)?.copy() ?: return
            positions[topic] = index
            fun current() = captureTarget?.detail === step && service.isCurrent(record)
            select(record, nodeId, detail = step, controls = DetailControls(
                topic, pages.size,
                move = { if (current()) read(topic, index + it) },
                switch = { delta ->
                    val next = topic + delta
                    if (current() && next in positions.indices) read(next, positions[next])
                },
                exit = { if (current()) select(record, nodeId) },
            ))
        }
        read(0, 0)
    }

    fun refreshSourceMarkers() = sourceHints.refreshOpenEditors()

    fun clear() {
        sourceSelection.cancel()
        sourceScrollAnimation.cancel()
        sourceHints.clear()
        diff.clear()
    }

    fun reset() {
        selectionGeneration++
        selectionRead?.close()
        activeRecordId = null
        activeNodeId = null
        captureTarget = null
        activeRecordRevision = null
        activeStaticPath = null
        sourceLocationMessage = null
        sourceNavigation.cancelChoices()
        clear()
    }

    override fun close() {
        disposed = true
        selectionRead?.close()
        sourceSelection.close()
        sourceNavigation.close()
        sourceScrollAnimation.dispose()
        diff.clear()
        sourceHints.dispose()
    }
}
