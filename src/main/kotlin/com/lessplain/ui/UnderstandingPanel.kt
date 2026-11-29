package com.lessplain.ui

import com.intellij.openapi.Disposable
import com.intellij.openapi.diagnostic.Logger
import com.intellij.ui.OnePixelSplitter
import com.intellij.util.ui.JBUI
import com.lessplain.core.LatestBackgroundRead
import com.lessplain.core.cancellationAwareResult
import com.lessplain.diagram.setReferencedNodes
import com.lessplain.ide.GraphLayerKey
import com.lessplain.ide.PanelCanvasRoute
import com.lessplain.ide.PanelPage
import com.lessplain.ide.UnderstandingService
import com.lessplain.model.UnderstandingRecord
import com.lessplain.storage.GraphReferenceTarget
import com.lessplain.storage.MaterialReference
import com.lessplain.storage.TutorialReferenceKind
import com.lessplain.storage.TutorialReferenceTarget
import com.lessplain.storage.graphMaterialReferences
import com.lessplain.storage.materialReferences
import com.lessplain.tutorial.TutorialEditorView
import com.lessplain.tutorial.TutorialLibrary
import com.lessplain.tutorial.TutorialPanelHost
import com.lessplain.tutorial.TutorialReadingState
import com.lessplain.tutorial.TutorialService
import com.lessplain.tutorial.referenceTitle
import java.awt.BorderLayout
import java.awt.CardLayout
import java.awt.Component
import java.awt.KeyboardFocusManager
import java.beans.PropertyChangeListener
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.SwingUtilities

private data class PreparedPanel(
    val request: UnderstandingPanelRequest,
    val data: UnderstandingPanelData,
    val canvas: QuestionCanvas?,
    val references: List<MaterialReference>,
)

/** 原生组件持续存活；读取只更新列表或实际发生修订的画布，不卸载搜索输入框。 */
internal class UnderstandingPanel(private val service: UnderstandingService) : JPanel(BorderLayout()), Disposable, TutorialPanelHost {
    private val cards = CardLayout()
    private val content = JPanel(cards)
    private val tutorialCards = CardLayout()
    private val tutorialContent = JPanel(tutorialCards)
    private val splitSave = javax.swing.Timer(200) { service.panelDisplay.save() }.apply { isRepeats = false }
    private val splitter = OnePixelSplitter(true, service.panelDisplay.splitProportion, 0.15f, 0.85f).apply {
        setHonorComponentsMinimumSize(false)
        firstComponent = content
        secondComponent = tutorialContent
        addPropertyChangeListener(com.intellij.openapi.ui.Splitter.PROP_PROPORTION) {
            service.panelDisplay.splitProportion = proportion
            splitSave.restart()
        }
    }
    private val focusManager = KeyboardFocusManager.getCurrentKeyboardFocusManager()
    private val focusListener = PropertyChangeListener { event ->
        val focused = event.newValue as? Component ?: return@PropertyChangeListener
        when {
            SwingUtilities.isDescendingFrom(focused, content) -> service.panelDisplay.focus(tutorial = false)
            SwingUtilities.isDescendingFrom(focused, tutorialContent) -> service.panelDisplay.focus(tutorial = true)
        }
    }
    private val message = JLabel("正在加载…")
    internal val history = HistoryPanel(service) { query ->
        historySearch = query
        historyPage = 0
        refresh()
    }
    private var historySearch = ""
    private var historyPage = 0
    private var disposed = false
    private var request: UnderstandingPanelRequest? = null
    private var loaded: PreparedPanel? = null
    private var canvasKey: List<Any?>? = null
    internal var canvas: PanelCanvasView? = null
        private set
    internal var tutorialPanel: TutorialPanel? = null
        private set
    private val tutorials = service.project.getService(TutorialService::class.java)
    private val tutorialHost = tutorials.navigation.attach(this)
    private var library: TutorialLibrary? = null
    private var revealedReferenceScope: GraphReferenceTarget? = null
    private var syncedGraph: GraphReferenceTarget? = null
    private var syncingSplitStep = false
    private var reverseSync: AutoCloseable? = null
    private val tutorialSubscription = tutorials.onChanged {
        if (service.panelTutorialId?.let(tutorials.store::isUnavailable) == true) {
            closeTutorial()
            service.forgetPanelTutorial()
        }
    }
    private val loader = LatestBackgroundRead<PreparedPanel>(service::readBackground, ::publish)
    private val subscription = service.onChanged(::refresh)
    private val selectionSubscription = service.onSelectionChanged { recordId, nodeId ->
        val scope = GraphReferenceTarget(recordId, nodeId)
        if (!syncingSplitStep) {
            reverseSync?.close()
            reverseSync = null
            syncTutorial(scope)
        }
        refreshSplitReferences(scope)
    }

    init {
        message.border = JBUI.Borders.empty(UnderstandingUiMetrics.PAGE_PADDING)
        content.add(history, "history")
        content.add(message, "message")
        add(splitter, BorderLayout.CENTER)
        focusManager.addPropertyChangeListener("permanentFocusOwner", focusListener)
        refresh()
    }

    private fun refresh() {
        if (disposed) return
        updateVisibility()
        if (tutorialContent.isVisible) refreshTutorial()
        if (!content.isVisible) {
            refreshSplitReferences()
            return
        }
        val historyVisible = service.panelDisplay.graphPage == PanelPage.HISTORY || service.panelRecordId == null
        val next = UnderstandingPanelRequest(
            if (historyVisible) PanelPage.HISTORY else PanelPage.CANVAS,
            service.panelRecordId, service.panelRootRecordId, service.panelLayers.toList(),
            if (historyVisible) historySearch else "", historyPage,
            history.filterFilePath.takeIf { historyVisible },
        )
        if (request != next) {
            request = next
            loaded = null
            if (historyVisible) {
                closeCanvas()
                updateHistory(null)
            } else if (canvasKey?.get(0) != (next.layers.lastOrNull()?.recordId ?: next.activeRecordId) ||
                canvasKey?.get(2) != next.layers.lastOrNull()?.nodeId) showMessage("正在加载…")
        }
        refreshSplitReferences()
        val split = service.panelDisplay.split
        val pending = service.resultInbox.pending()
        loader.request {
            val data = readUnderstandingPanelData(service.repository, next, pending)
            (data.history + listOfNotNull(data.selected, data.displayed)).forEach(service.storage::remember)
            data.hierarchy.flatMap { it.layers }.distinctBy { it.recordId }.forEach { service.storage.loadRecord(it.recordId) }
            data.hierarchyRootId?.let { service.storage.loadRecord(it) }
            data.displayed?.let { service.storage.rememberBrowse(it.id, data.initialBrowse ?: service.storage.loadBrowse(it.id)) }
            val questionCanvas = next.layers.lastOrNull()?.let { layer ->
                data.displayed?.let { record ->
                    buildQuestionCanvas(service, record, layer.nodeId,
                        questionsForNode(service, record, layer.nodeId), record.revision).also { canvas ->
                        canvas.sources.values.forEach { service.storage.remember(it.record) }
                    }
                }
            }
            val references = if (split && next.page == PanelPage.CANVAS) cancellationAwareResult {
                val ids = questionCanvas?.sources?.values?.map { it.record.id }?.distinct()
                    ?: listOfNotNull(data.displayed?.id)
                ids.flatMap(service.repository::graphMaterialReferences)
            }.onFailure { Logger.getInstance(UnderstandingPanel::class.java).warn("无法读取分屏引用", it) }
                .getOrDefault(emptyList()) else emptyList()
            PreparedPanel(next, data, questionCanvas, references)
        }
    }

    private fun syncTutorial(scope: GraphReferenceTarget) {
        if (syncingSplitStep || !service.panelDisplay.split || service.panelDisplay.graphPage != PanelPage.CANVAS || syncedGraph == scope) return
        val links = loaded?.references.orEmpty()
        val target = links.asSequence().filter { it.graph == scope || it.graph == GraphReferenceTarget(scope.recordId) }
            .filter { it.tutorial.kind != TutorialReferenceKind.FOLDER }
            .sortedWith(compareBy({ it.graph != scope }, { it.tutorial.kind != TutorialReferenceKind.STEP }))
            .map { it.tutorial }.firstOrNull { tutorials.referenceTitle(it) != null }
        if (target == null) {
            syncedGraph = null
            return
        }
        syncedGraph = scope
        syncingSplitStep = true
        try {
            val current = tutorialPanel?.view
            if (current?.id == target.id) {
                if (target.kind == TutorialReferenceKind.STEP) {
                    if (current.stepMode) current.steps.select(target.stepId)
                    else {
                        current.showDetail(current.steps.find(target.stepId))
                        tutorialLibrary().selectReference(target)
                    }
                }
            } else {
                if (service.panelTutorialId != null) service.showTutorialPage(activate = false)
                tutorialLibrary().selectReference(target)
            }
        } finally { syncingSplitStep = false }
    }

    private fun syncGraph(id: String, stepId: String) {
        if (syncingSplitStep || !service.panelDisplay.split) return
        reverseSync?.close()
        val step = TutorialReferenceTarget(TutorialReferenceKind.STEP, id, stepId)
        val file = TutorialReferenceTarget(TutorialReferenceKind.FILE, id)
        val visibleTargets = canvas?.referenceNodes?.values.orEmpty().toSet()
        reverseSync = service.readBackground({
            val links = service.repository.materialReferences(step) + service.repository.materialReferences(file)
            val target = links.asSequence().filter { it.graph.nodeId != null }
                .sortedWith(compareBy({ it.tutorial != step }, { it.graph !in visibleTargets }))
                .firstOrNull()?.graph
            target?.let {
                val record = service.storage.loadRecord(it.recordId)
                if (service.storage.browse(record.id) == null) {
                    service.storage.rememberBrowse(record.id, service.storage.loadBrowse(record.id))
                }
                it to record
            }
        }) { result ->
            reverseSync = null
            if (!disposed && service.panelDisplay.split) {
                result.onSuccess { destination ->
                    destination?.let { (target, record) -> selectLinkedGraph(target, record) }
                }.onFailure(service::storageFailed)
            }
        }
    }

    private fun selectLinkedGraph(target: GraphReferenceTarget, record: UnderstandingRecord) {
        if (record.id == service.activeRecordId && target.nodeId == service.activeNodeId) return
        syncedGraph = target
        syncingSplitStep = true
        try {
            if (service.panelDisplay.graphPage == PanelPage.CANVAS && target in canvas?.referenceNodes?.values.orEmpty()) {
                service.select(record, target.nodeId, navigateSource = false)
            } else service.showRoot(record, target.nodeId, activatePane = false)
        } finally { syncingSplitStep = false }
    }

    /** 同步引用标记和目录可见位置。 */
    private fun refreshSplitReferences(selection: GraphReferenceTarget? = null) {
        val view = canvas
        if (!service.panelDisplay.split || service.panelDisplay.graphPage != PanelPage.CANVAS || view?.isVisible != true) {
            library?.setLinkedTargets(emptySet())
            view?.diagram?.setReferencedNodes(emptySet())
            revealedReferenceScope = null
            syncedGraph = null
            return
        }
        val links = loaded?.references.orEmpty()
        val scope = selection?.takeIf { it in view.referenceNodes.values } ?: view.referenceScope
        val targets = links.filter { it.graph == scope }.mapTo(linkedSetOf()) { it.tutorial }
        library?.setLinkedTargets(targets)
        val showingDirectory = service.panelTutorialId == null
        val reveal = scope.takeIf { showingDirectory && targets.isNotEmpty() }
        val shouldReveal = reveal != null && reveal != revealedReferenceScope
        revealedReferenceScope = reveal
        if (shouldReveal) library?.scrollToFirstReference(targets)

        val selected = if (showingDirectory) library?.selectedReferences()
            else service.panelTutorialId?.let { setOf(TutorialReferenceTarget(TutorialReferenceKind.FILE, it)) }
        val graphTargets = links.filter { link ->
            selected == null || link.tutorial in selected ||
                link.tutorial.kind == TutorialReferenceKind.STEP &&
                TutorialReferenceTarget(TutorialReferenceKind.FILE, link.tutorial.id) in selected
        }.mapTo(hashSetOf()) { it.graph }
        view.diagram.setReferencedNodes(view.referenceNodes.filterValues { it in graphTargets }.keys)
    }

    private fun updateVisibility() {
        val showGraph = service.panelDisplay.showGraph
        val showTutorial = service.panelDisplay.showTutorial
        if (content.isVisible == showGraph && tutorialContent.isVisible == showTutorial) return
        content.isVisible = showGraph
        tutorialContent.isVisible = showTutorial
        splitter.revalidate()
        splitter.repaint()
    }

    private fun refreshTutorial() {
        val id = service.panelTutorialId
        if (id == null) {
            closeTutorial()
            tutorialLibrary()
            tutorialCards.show(tutorialContent, "tutorials")
        } else if (tutorials.store.isUnavailable(id)) {
            service.forgetPanelTutorial()
        } else {
            displayTutorial(id, null)
        }
    }

    private fun publish(result: Result<PreparedPanel>) {
        if (disposed || request == null || !service.panelDisplay.showGraph) return
        result.onFailure { failure ->
            if (request?.page == PanelPage.HISTORY) updateHistory(Result.failure(failure))
            else if (loaded == null || canvas == null) showMessage("图无法加载：${failure.message}")
            else service.storageFailed(failure)
        }.onSuccess { prepared ->
            if (prepared.request != request) return@onSuccess
            loaded = prepared
            val data = prepared.data
            if (prepared.request.page == PanelPage.HISTORY) {
                if (data.history.isEmpty() && historyPage > 0) {
                    historyPage--
                    refresh()
                } else updateHistory(Result.success(data))
                return@onSuccess
            }
            val record = data.displayed
            if (record == null) {
                service.panelRecordId = null
                service.showHistory()
                return@onSuccess
            }
            val key = listOf(record.id, record.revision, prepared.request.layers.lastOrNull()?.nodeId, prepared.canvas)
            if (canvasKey != key) {
                closeCanvas()
                com.lessplain.core.cancellationAwareResult {
                    PanelCanvasView(service, record, prepared.request.layers.lastOrNull()?.nodeId,
                        data.initialBrowse, prepared.canvas, ::openQuestions)
                }.onSuccess {
                    canvas = it
                    canvasKey = key
                    content.add(it, "canvas")
                }.onFailure {
                    showMessage("图无法加载：${it.message}")
                    return@onSuccess
                }
            }
            canvas?.showAnswer(service.panelAnswer)
            canvas?.update(data.hierarchy, prepared.request.layers, service.panelFocusQuestionId,
                service.canReturnToPrevious, service.returnLabel, ::navigateTo, service::returnToPrevious)
            cards.show(content, "canvas")
            canvas?.referenceScope?.let(::syncTutorial)
            refreshSplitReferences()
            service.panelSession.remember(PanelCanvasRoute(data.hierarchyRootId ?: record.id, prepared.request.layers))
            revalidate()
            repaint()
        }
    }

    private fun updateHistory(result: Result<UnderstandingPanelData>?) {
        history.update(result, historyPage, {
            if (historyPage > 0) { historyPage--; refresh() }
        }, { historyPage++; refresh() })
        cards.show(content, "history")
    }

    private fun navigateTo(index: Int) {
        val prepared = loaded ?: return
        val destination = prepared.data.hierarchy.getOrNull(index) ?: return
        val layer = destination.layers.lastOrNull()
        val target = (layer?.recordId ?: prepared.data.hierarchyRootId)?.let(service.storage::record) ?: return
        service.panelLayers = destination.layers
        service.panelRootRecordId = prepared.data.hierarchyRootId.takeIf { destination.layers.isNotEmpty() }
        service.panelFocusQuestionId = null
        service.panelAnswer = null
        selectTarget(target, layer?.nodeId)
    }

    private fun openQuestions(record: UnderstandingRecord, nodeId: String) {
        if (service.panelLayers.isEmpty()) service.panelRootRecordId = record.id
        service.panelLayers = service.panelLayers + FollowUpLayer(record.id, nodeId)
        service.panelFocusQuestionId = null
        service.panelAnswer = null
        selectTarget(record, nodeId)
    }

    private fun selectTarget(record: UnderstandingRecord, nodeId: String?) {
        service.panelRecordId = record.id
        service.select(record, nodeId,
            navigateSource = !service.graphStates.get(GraphLayerKey(record.id, nodeId)).navigationPinned)
        service.notifyChanged()
    }

    private fun showMessage(text: String) {
        message.text = text
        cards.show(content, "message")
    }

    private fun closeCanvas() {
        canvas?.let { content.remove(it); it.close() }
        canvas = null
        canvasKey = null
    }

    override fun showTutorial(id: String, reading: TutorialReadingState?): TutorialEditorView {
        check(!disposed)
        if (service.panelDisplay.activePage == PanelPage.CANVAS) service.panelDisplay.ensureSplit()
        val view = displayTutorial(id, reading)
        service.showTutorialPage(id)
        updateVisibility()
        refreshSplitReferences()
        return view
    }

    private fun displayTutorial(id: String, reading: TutorialReadingState?): TutorialEditorView {
        tutorialPanel?.takeIf { it.tutorialId == id && reading == null }?.let {
            return it.view
        }
        val next = TutorialPanel(service, id, reading, back = {
            closeTutorial()
            service.showTutorialPage()
        })
        library?.saveViewport()
        closeTutorial()
        tutorialPanel = next
        next.view.onStepSelected = { syncGraph(id, it) }
        tutorialContent.add(next, "tutorialPanel")
        tutorialCards.show(tutorialContent, "tutorialPanel")
        return next.view
    }

    private fun tutorialLibrary(): TutorialLibrary = library ?: TutorialLibrary(service.project).also {
        library = it
        it.onReferenceSelectionChanged = { refreshSplitReferences() }
        it.onStepSelected = ::syncGraph
        tutorialContent.add(it, "tutorials")
    }

    override fun revealReference(target: TutorialReferenceTarget) {
        service.panelDisplay.ensureSplit()
        service.showTutorialPage()
        updateVisibility()
        refreshTutorial()
        refreshSplitReferences()
        tutorialLibrary().selectReference(target)
    }

    override fun currentTutorial(id: String) = tutorialPanel?.takeIf { it.tutorialId == id }?.view

    override fun releaseTutorial(id: String) {
        if (tutorialPanel?.tutorialId == id) closeTutorial()
    }

    private fun closeTutorial() {
        tutorialPanel?.let { tutorialContent.remove(it); it.close() }
        tutorialPanel = null
    }

    override fun dispose() {
        if (disposed) return
        disposed = true
        splitSave.stop()
        service.panelDisplay.splitProportion = splitter.proportion
        service.panelDisplay.save()
        subscription.close()
        selectionSubscription.close()
        reverseSync?.close()
        focusManager.removePropertyChangeListener("permanentFocusOwner", focusListener)
        tutorialSubscription.close()
        tutorialHost.close()
        loader.close()
        history.close()
        library?.dispose()
        closeTutorial()
        closeCanvas()
        removeAll()
    }
}
