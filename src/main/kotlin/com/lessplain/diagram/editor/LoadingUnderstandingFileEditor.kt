package com.lessplain.diagram.editor

import com.lessplain.diagram.openExistingEditor

import com.intellij.openapi.Disposable
import com.intellij.openapi.fileEditor.*
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.UserDataHolderBase
import com.intellij.openapi.util.text.HtmlChunk
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.util.ui.JBUI
import com.lessplain.core.LatestBackgroundRead
import com.lessplain.core.StaticExplorer
import com.lessplain.core.graph.FollowUpLayer
import com.lessplain.core.graph.GraphHierarchyEntry
import com.lessplain.core.graph.QuestionCanvas
import com.lessplain.core.graph.SourceNode
import com.lessplain.core.graph.buildQuestionCanvas
import com.lessplain.core.graph.graphHierarchyEntries
import com.lessplain.diagram.UnderstandingVirtualFile
import com.lessplain.diagram.binding.NavigationStateScope
import com.lessplain.diagram.binding.bindDiagramSourceNavigation
import com.lessplain.diagram.binding.bindGraphState
import com.lessplain.diagram.binding.bindNodeContextCopy
import com.lessplain.diagram.binding.graphBrowseState
import com.lessplain.diagram.controls.DiagramHierarchyItem
import com.lessplain.diagram.createUnderstandingDiagram
import com.lessplain.diagram.openRecordInEditor
import com.lessplain.ide.UnderstandingService
import com.lessplain.ide.canvas.CanvasDraftHost
import com.lessplain.ide.canvas.GraphLayerKey
import com.lessplain.ide.uiRead
import com.lessplain.model.UnderstandingRecord
import com.lessplain.ui.canvas.bindContentActions
import com.lessplain.ui.components.CanvasUiFonts
import com.lessplain.ui.components.UnderstandingUiMetrics
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.beans.PropertyChangeListener
import java.beans.PropertyChangeSupport
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel

internal data class PreparedUnderstandingEditor(val record: UnderstandingRecord, val canvas: QuestionCanvas?)

/** 同步创建只返回轻量外壳，数据库和追问画布在项目后台作用域准备。 */
internal class LoadingUnderstandingFileEditor(private val project: Project, private val file: UnderstandingVirtualFile) :
    UserDataHolderBase(), FileEditor {
    private val panel = JPanel(BorderLayout()).apply { add(JLabel("正在加载…"), BorderLayout.CENTER) }
    private val changes = PropertyChangeSupport(this)
    private var delegate: UnderstandingEditorContent? = null
    private var disposed = false
    private var disableNavigation = false
    private val service = project.getService(UnderstandingService::class.java)
    private val loader = LatestBackgroundRead<PreparedUnderstandingEditor>(service::readBackground) { result ->
        if (!disposed) result.onSuccess { prepared -> uiRead {
            delegate?.let(Disposer::dispose)
            file.update(prepared.record)
            delegate = UnderstandingEditorContent(project, file, prepared).also {
                if (disableNavigation) it.disableAutomaticSourceNavigation()
                panel.removeAll()
                panel.add(it.component, BorderLayout.CENTER)
                panel.revalidate()
                panel.repaint()
                FileEditorManager.getInstance(project).updateFilePresentation(file)
            }
        } }
            .onFailure { failure ->
                if (delegate == null) {
                    panel.removeAll(); panel.add(JLabel("图无法加载：${failure.message}")); panel.revalidate(); panel.repaint()
                } else service.storageFailed(failure)
            }
    }

    init { reload() }

    /** 只重建包含该记录的画布；无关标签页及其输入保持不动。 */
    internal fun refreshRecord(recordId: String) {
        if (!disposed && (recordId == file.recordId || delegate?.dependsOn(recordId) == true ||
                delegate == null && file.questionNodeId != null)) reload()
    }

    private fun reload() {
        loader.request {
            val record = service.storage.loadRecord(file.recordId)
            service.storage.rememberBrowse(record.id, service.storage.loadBrowse(record.id))
            val canvas = file.questionNodeId?.let { node ->
                buildQuestionCanvas(service.repository, record, node)
            }
            canvas?.sources?.values?.forEach { service.storage.remember(it.record) }
            PreparedUnderstandingEditor(record, canvas)
        }
    }

    fun disableAutomaticSourceNavigation() {
        disableNavigation = true; delegate?.disableAutomaticSourceNavigation()
    }


    override fun getComponent(): JComponent = panel
    override fun getPreferredFocusedComponent(): JComponent = delegate?.preferredFocusedComponent ?: panel
    override fun getName(): String = file.name
    override fun setState(state: FileEditorState) = Unit
    override fun isModified(): Boolean = false
    override fun isValid(): Boolean = !disposed
    override fun getFile(): VirtualFile = file
    override fun addPropertyChangeListener(listener: PropertyChangeListener) =
        changes.addPropertyChangeListener(listener)

    override fun removePropertyChangeListener(listener: PropertyChangeListener) =
        changes.removePropertyChangeListener(listener)

    override fun dispose() {
        disposed = true; loader.close(); delegate?.let(Disposer::dispose); panel.removeAll()
    }
}

private class UnderstandingEditorContent(
    private val project: Project, private val virtualFile: UnderstandingVirtualFile,
    prepared: PreparedUnderstandingEditor
) : Disposable {
    private val service = project.getService(UnderstandingService::class.java)
    private val record = prepared.record
    private val graphKey = GraphLayerKey(record.id, virtualFile.questionNodeId)
    private val questionCanvas = prepared.canvas
    private val builder = (questionCanvas?.let { canvas ->
        createUnderstandingDiagram(
            canvas.record, graphBrowseState(service, graphKey),
            clusters = canvas.clusters
        )
    } ?: createUnderstandingDiagram(
        record, graphBrowseState(service, graphKey), prepared = service.preparedLayout,
    )).apply {
        bindGraphState(service.graphStates, graphKey, NavigationStateScope.EDITOR_LOCAL)
        if (questionCanvas != null) transition.arrival = false
    }
    private val explorer = (questionCanvas?.record ?: record).graph.nodes.firstOrNull()?.let {
        val saved = graphBrowseState(service, graphKey)
        StaticExplorer(
            (questionCanvas?.record ?: record).graph, saved?.staticPath.orEmpty(), saved?.nodeId,
            saved?.navigationState, scopes = questionCanvas?.sources?.mapValues { it.value.record.id }.orEmpty()
        )
    }
    private val navigation = bindDiagramSourceNavigation(service, graphKey, builder, explorer, record, questionCanvas)
    private val questionSelection = builder.onQuestionBadgeClicked { nodeId ->
        val source = questionCanvas?.sources?.get(nodeId)
            ?: if (questionCanvas == null) SourceNode(record, nodeId) else null
        source?.let {
            service.select(it.record, it.nodeId, navigateSource = false)
            openRecordInEditor(project, it.record, it.nodeId, replace = virtualFile)
        }
    }
    private val copySelection = builder.bindNodeContextCopy(service) { nodeId ->
        questionCanvas?.sources?.get(nodeId) ?: if (questionCanvas == null) SourceNode(record, nodeId) else null
    }
    private val content = builder.bindContentActions(
        service,
        record.id,
        { nodeId ->
            questionCanvas?.sources?.get(nodeId) ?: if (questionCanvas == null) SourceNode(record, nodeId) else null
        },
        { id -> questionCanvas?.clusterSources?.get(id) },
        titleRecord = record.takeIf { questionCanvas == null },
        onStaleSource = navigation::close,
        draftHost = CanvasDraftHost(graphKey, editor = true),
    )

    private val backButton = JButton("‹ 返回").apply {
        toolTipText = HtmlChunk.text("返回上一级理解图").toString()
        addActionListener {
            virtualFile.parentFile?.let { parent ->
                openExistingEditor(project, parent)
                FileEditorManager.getInstance(project).closeFile(virtualFile)
            }
        }
    }
    private val header = JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(UnderstandingUiMetrics.GAP), 0)).apply {
        isOpaque = false
        border = JBUI.Borders.empty(UnderstandingUiMetrics.SMALL_GAP, UnderstandingUiMetrics.SMALL_GAP)
        add(backButton)
    }
    private val panel = JPanel(BorderLayout()).apply {
        add(builder.jComponent, BorderLayout.CENTER)
        val references = builder.nodeIds.mapNotNull { id ->
            val source = questionCanvas?.sources?.get(id) ?: if (questionCanvas == null) SourceNode(record, id) else null
            source?.let { id to com.lessplain.storage.GraphReferenceTarget(it.record.id, it.nodeId) }
        }.toMap()
        add(com.lessplain.explore.ReadingDock(builder, service, questionCanvas != null, references), BorderLayout.SOUTH)
    }
    private val fonts = CanvasUiFonts(listOf(backButton), onRefreshed = { panel.revalidate() })
    private var disposed = false
    private val hierarchyLoader: LatestBackgroundRead<List<GraphHierarchyEntry>>
    private val hierarchyChanged: AutoCloseable

    init {
        val lineage = generateSequence(virtualFile) { it.parentFile }.toList().asReversed()
        val rootRecordId = lineage.first().recordId
        val currentLayers = lineage.drop(1).mapNotNull { file ->
            file.questionNodeId?.let { FollowUpLayer(file.recordId, it) }
        }
        hierarchyLoader = LatestBackgroundRead(service::readBackground) { loaded ->
            loaded.onSuccess { hierarchyEntries ->
                builder.setHierarchy(hierarchyEntries.mapIndexed { index, entry ->
                    DiagramHierarchyItem(entry.title, entry.depth, index, entry.layers == currentLayers)
                }) { index ->
                    hierarchyEntries.getOrNull(index)?.takeIf { it.layers != currentLayers }?.let { destination ->
                        val root = service.storage.record(rootRecordId) ?: return@let
                        var destinationFile = service.editorFile(root).apply { parentFile = null }
                        destination.layers.forEach { layer ->
                            val child = service.editorFile(
                                service.storage.record(layer.recordId) ?: return@forEach,
                                layer.nodeId
                            )
                            child.parentFile = destinationFile
                            destinationFile = child
                        }
                        if (destinationFile != virtualFile) {
                            openExistingEditor(project, destinationFile)
                            FileEditorManager.getInstance(project).closeFile(virtualFile)
                        }
                    }
                }

            }
        }
        fun refreshHierarchy() = hierarchyLoader.request {
            graphHierarchyEntries(service.repository, rootRecordId, service.storage::remember)
        }
        hierarchyChanged = service.onChanged(::refreshHierarchy)
        refreshHierarchy()
        refreshHeader()
    }

    private fun refreshHeader() {
        if (virtualFile.parentFile == null) panel.remove(header) else panel.add(header, BorderLayout.NORTH)
        panel.revalidate()
        panel.repaint()
    }

    fun dependsOn(recordId: String): Boolean = record.id == recordId ||
        questionCanvas?.sources?.values?.any { it.record.id == recordId } == true

    fun disableAutomaticSourceNavigation() {
        builder.navigationPinned = true
    }

    val component: JComponent get() = panel
    val preferredFocusedComponent: JComponent get() = builder.jComponent

    override fun dispose() {
        disposed = true
        navigation.close()
        questionSelection.close()
        copySelection.close()
        content.close()
        hierarchyChanged.close()
        hierarchyLoader.close()
        fonts.close()
        Disposer.dispose(builder)
        panel.removeAll()
    }
}
