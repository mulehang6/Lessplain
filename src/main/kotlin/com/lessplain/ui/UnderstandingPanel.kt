package com.lessplain.ui

import com.intellij.openapi.Disposable
import com.intellij.openapi.diagnostic.Logger
import com.intellij.ui.OnePixelSplitter
import com.intellij.util.ui.JBUI
import com.lessplain.core.LatestBackgroundRead
import com.lessplain.core.cancellationAwareResult
import com.lessplain.core.graph.FollowUpLayer
import com.lessplain.core.graph.QuestionCanvas
import com.lessplain.core.graph.buildQuestionCanvas
import com.lessplain.ide.UnderstandingService
import com.lessplain.ide.canvas.GraphLayerKey
import com.lessplain.ide.canvas.PanelCanvasRoute
import com.lessplain.ide.canvas.PanelPage
import com.lessplain.model.UnderstandingRecord
import com.lessplain.storage.GraphReferenceTarget
import com.lessplain.storage.MaterialReference
import com.lessplain.storage.TutorialReferenceTarget
import com.lessplain.storage.graphMaterialReferences
import com.lessplain.tutorial.TutorialReadingState
import com.lessplain.tutorial.TutorialService
import com.lessplain.tutorial.catalog.CatalogItem
import com.lessplain.tutorial.catalog.TutorialLibrary
import com.lessplain.tutorial.editor.TutorialEditorView
import com.lessplain.tutorial.editor.TutorialPanelHost
import com.lessplain.ui.canvas.PanelCanvasView
import com.lessplain.ui.canvas.UnderstandingPanelData
import com.lessplain.ui.canvas.UnderstandingPanelRequest
import com.lessplain.ui.canvas.readUnderstandingPanelData
import com.lessplain.ui.components.UnderstandingUiMetrics
import com.lessplain.ui.history.HistoryPanel
import com.lessplain.ui.materials.TutorialPanel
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
    private val lessonTrail = mutableMapOf<List<FollowUpLayer>, LessonBookmark>()
    private data class LessonBookmark(val graph: String, val point: Pair<String, com.lessplain.diagram.lesson.ReadingPoint?>)
    private var previousLayers = emptyList<FollowUpLayer>()
    private var canvasKey: List<Any?>? = null
    internal var canvas: PanelCanvasView? = null
        private set
    internal var tutorialPanel: TutorialPanel? = null
        private set
    private val tutorials = service.project.getService(TutorialService::class.java)
    private val tutorialHost = tutorials.navigation.attach(this)
    private var library: TutorialLibrary? = null
    private val splitReferences = GraphTutorialSplitBinding(
        service, tutorials, { canvas }, { library }, ::tutorialLibrary, { loaded?.references.orEmpty() },
    )
    private val tutorialSubscription = tutorials.onChanged {
        if (service.panelTutorialId?.let(tutorials.store::isUnavailable) == true) {
            closeTutorial()
            service.forgetPanelTutorial()
        }
    }
    private val loader = LatestBackgroundRead<PreparedPanel>(service::readBackground, ::publish)
    private val subscription = service.onChanged(::refresh)
    private val selectionSubscription = service.onSelectionChanged { recordId, nodeId ->
        splitReferences.graphSelectionChanged(GraphReferenceTarget(recordId, nodeId))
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
            splitReferences.refresh()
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
        splitReferences.refresh()
        val split = service.panelDisplay.split
        val pending = service.resultInbox.pending()
        loader.request {
            val data = readUnderstandingPanelData(service.repository, next, pending, service.storage::remember)
            listOfNotNull(data.history.preview, data.selected, data.displayed).forEach(service.storage::remember)
            data.displayed?.let { service.storage.rememberBrowse(it.id, data.initialBrowse ?: service.storage.loadBrowse(it.id)) }
            val questionCanvas = next.layers.lastOrNull()?.let { layer ->
                data.displayed?.let { record ->
                    buildQuestionCanvas(service.repository, record, layer.nodeId).also { canvas ->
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
                if (data.history.records.isEmpty() && historyPage > 0) {
                    historyPage--
                    refresh()
                } else {
                    updateHistory(Result.success(data))
                    if (historyPage == 0 && historySearch.isBlank() && prepared.request.filePath == null) {
                        service.prepareLayout(data.history.preview, content.width)
                    }
                }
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
                    val path = prepared.request.layers
                    if (path != previousLayers) {
                        val returning = path.size < previousLayers.size && previousLayers.take(path.size) == path
                        it.diagram.transition.arrival = returning
                        if (returning) it.diagram.lessons.restore = lessonTrail.remove(path)
                            ?.takeIf { entry -> entry.graph == it.diagram.record.id }?.point
                        previousLayers = path
                    }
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
            canvas?.referenceScope?.let(splitReferences::syncTutorial)
            splitReferences.refresh()
            service.panelSession.remember(PanelCanvasRoute(data.hierarchyRootId ?: record.id, prepared.request.layers))
            revalidate()
            repaint()
        }
    }

    private fun updateHistory(result: Result<UnderstandingPanelData>?) {
        history.update(result?.map { it.history }, historyPage, {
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
        val diagram = canvas?.diagram
        val path = service.panelLayers
        lessonTrail.keys.removeIf { it.size >= path.size }
        diagram?.lessons?.size?.node?.let {
            lessonTrail[path] = LessonBookmark(diagram.record.id, it to diagram.lessons.outline?.selected)
        }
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
        splitReferences.refresh()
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
        next.view.onStepSelected = { splitReferences.syncGraph(id, it) }
        tutorialContent.add(next, "tutorialPanel")
        tutorialCards.show(tutorialContent, "tutorialPanel")
        return next.view
    }

    private fun tutorialLibrary(): TutorialLibrary = library ?: TutorialLibrary(service.project).also {
        library = it
        it.onReferenceSelectionChanged = { splitReferences.refresh() }
        it.onStepSelected = splitReferences::syncGraph
        tutorialContent.add(it, "tutorials")
    }

    override fun revealReference(target: TutorialReferenceTarget) {
        service.panelDisplay.ensureSplit()
        service.showTutorialPage()
        updateVisibility()
        refreshTutorial()
        splitReferences.refresh()
        tutorialLibrary().selectReference(target)
    }

    override fun currentTutorial(id: String) = tutorialPanel?.takeIf { it.tutorialId == id }?.view

    override fun continueIn(item: CatalogItem, delta: Int) {
        service.showTutorialPage()
        updateVisibility()
        refreshTutorial()
        tutorialLibrary().continueIn(item, delta)
    }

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
        splitReferences.close()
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
