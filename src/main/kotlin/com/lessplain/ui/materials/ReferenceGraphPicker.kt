package com.lessplain.ui.materials

import com.intellij.openapi.util.Disposer
import com.intellij.ui.OnePixelSplitter
import com.intellij.util.ui.JBUI
import com.lessplain.core.LatestBackgroundRead
import com.lessplain.diagram.UnderstandingDiagram
import com.lessplain.diagram.interaction.selectUnderstandingNode
import com.lessplain.diagram.createUnderstandingDiagram
import com.lessplain.ide.UnderstandingService
import com.lessplain.model.UnderstandingRecord
import com.lessplain.storage.*
import com.lessplain.tutorial.catalog.TutorialLibrary
import com.lessplain.ui.history.HISTORY_PAGE_SIZE
import com.lessplain.ui.history.HistoryPage
import com.lessplain.ui.components.PopupUi
import com.lessplain.ui.history.HistoryPanel
import java.awt.BorderLayout
import java.awt.CardLayout
import java.awt.FlowLayout
import javax.swing.JButton
import javax.swing.JLabel
import javax.swing.JPanel

/** 左侧选择引用范围，右侧管理这个范围的完整教程目录。 */
internal class ReferenceGraphPicker(
    private val service: UnderstandingService,
    private val origin: TutorialReferenceTarget,
    private val writable: () -> Boolean,
    private val title: (TutorialReferenceTarget) -> String?,
    private val change: (MaterialReference, Boolean) -> Unit,
    private val openGraph: (GraphReferenceTarget) -> Unit,
    private val openTutorial: (TutorialReferenceTarget) -> Unit,
) : JPanel(BorderLayout()), AutoCloseable {
    private val cards = CardLayout()
    private val content = JPanel(cards)
    private val canvas = JPanel(BorderLayout())
    private val scopeLabel = JLabel().apply { putClientProperty("html.disable", true) }
    private val open = JButton()
    private val catalog = TutorialLibrary(service.project,
        pick = ::chooseTutorial,
        removeReference = if (writable()) ({ tutorial -> scope()?.let { change(MaterialReference(it, tutorial), false) } }) else null,
    )
    private var page = 0
    private var query = ""
    private var requestedGraph: String? = null
    private var record: UnderstandingRecord? = null
    private var diagram: UnderstandingDiagram? = null
    private var selectedNode: String? = null
    private var references: Map<String?, Set<TutorialReferenceTarget>> = emptyMap()
    private val history: HistoryPanel = HistoryPanel(service, chooseGraph = ::chooseGraph) {
        query = it
        page = 0
        refreshHistory()
    }
    val focusTarget get() = history.search.textEditor
    private val reader = LatestBackgroundRead<HistoryPage>(service::readBackground) { result ->
        history.update(result, page, { page--; refreshHistory() }, { page++; refreshHistory() })
    }
    private val graphReader = LatestBackgroundRead<Pair<UnderstandingRecord, List<MaterialReference>>>(service::readBackground) { result ->
        result.onSuccess { (graph, values) ->
            if (graph.id == requestedGraph) showGraph(graph, values)
        }.onFailure {
            back()
            history.records.list.emptyText.text = it.message ?: "无法读取图"
        }
    }

    init {
        open.addActionListener { scope()?.let(openGraph) }
        val left = JPanel(BorderLayout()).apply {
            add(JPanel(FlowLayout(FlowLayout.LEADING)).apply {
                add(JButton("返回图列表").apply { addActionListener { back() } })
                add(open)
            }, BorderLayout.NORTH)
            add(canvas, BorderLayout.CENTER)
        }
        val right = JPanel(BorderLayout()).apply {
            scopeLabel.border = JBUI.Borders.empty(7, PopupUi.PADDING, 0, PopupUi.PADDING)
            add(scopeLabel, BorderLayout.NORTH)
            add(catalog, BorderLayout.CENTER)
        }
        val split = OnePixelSplitter(false, 0.56f).apply {
            setHonorComponentsMinimumSize(false)
            firstComponent = left
            secondComponent = right
        }
        content.add(history, "graphs")
        content.add(split, "graph")
        add(content, BorderLayout.CENTER)
        refreshHistory()
    }

    private fun refreshHistory() {
        history.update(null, page, {}, {})
        val text = query
        val offset = page * HISTORY_PAGE_SIZE
        reader.request {
            val records = service.repository.recordHeaders(text, offset, HISTORY_PAGE_SIZE)
            HistoryPage(records.items, offset + records.items.size < records.total)
        }
    }

    private fun chooseGraph(id: String) {
        requestedGraph = id
        refreshReferences()
    }

    fun refreshReferences() {
        val id = requestedGraph ?: return
        graphReader.request { service.repository.getRecord(id) to service.repository.graphMaterialReferences(id) }
    }

    private fun showGraph(graph: UnderstandingRecord, values: List<MaterialReference>) {
        references = values.filter { title(it.tutorial) != null }
            .groupBy { it.graph.nodeId }.mapValues { (_, links) -> links.mapTo(linkedSetOf()) { it.tutorial } }
        if (record?.id != graph.id || record?.revision != graph.revision) {
            val sameGraph = record?.id == graph.id
            val previousNode = selectedNode.takeIf { sameGraph }
            closeDiagram()
            record = graph
            val view = createUnderstandingDiagram(graph)
            diagram = view
            view.autoFollowNode = false
            view.header.bindReference({ selectScope(null) }, description = "整张图的教程引用")
            view.onNodeSelected { node ->
                if (graph.graph.nodes.any { it.id == node && it.kind != "placeholder" }) selectScope(node)
            }
            canvas.add(view, BorderLayout.CENTER)
            cards.show(content, "graph")
            if (!sameGraph) catalog.revealReference(origin)
            view.requestFocusInWindow()
            selectedNode = previousNode?.takeIf { id -> graph.graph.nodes.any { it.id == id } }
            selectedNode?.let { view.selectUnderstandingNode(it) }
        }
        diagram?.setReferencedNodes(references.keys.filterNotNull().toSet())
        selectScope(selectedNode)
    }

    private fun scope(): GraphReferenceTarget? = record?.let { GraphReferenceTarget(it.id, selectedNode) }

    private fun chooseTutorial(tutorial: TutorialReferenceTarget) {
        val target = scope() ?: return
        if (tutorial in references[target.nodeId].orEmpty()) openTutorial(tutorial)
        else change(MaterialReference(target, tutorial), true)
    }

    private fun selectScope(nodeId: String?) {
        selectedNode = nodeId
        if (nodeId == null) diagram?.pathHighlights?.clearSelection()
        val label = record?.graph?.nodes?.firstOrNull { it.id == nodeId }?.label
        scopeLabel.text = label ?: "整张图的教程引用"
        scopeLabel.toolTipText = scopeLabel.text
        open.text = if (nodeId == null) "打开图" else "打开节点"
        catalog.setLinkedTargets(references[nodeId].orEmpty(), expandMatches = true)
    }

    private fun back() {
        requestedGraph = null
        closeDiagram()
        cards.show(content, "graphs")
        focusTarget.requestFocusInWindow()
    }

    private fun closeDiagram() {
        diagram?.let { canvas.remove(it); Disposer.dispose(it) }
        diagram = null
        record = null
        selectedNode = null
    }

    override fun close() {
        reader.close()
        graphReader.close()
        history.close()
        catalog.dispose()
        closeDiagram()
    }
}
