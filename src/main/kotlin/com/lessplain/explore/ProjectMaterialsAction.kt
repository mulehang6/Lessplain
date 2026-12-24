package com.lessplain.explore

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.util.Disposer
import com.intellij.util.ui.JBUI
import com.lessplain.diagram.createUnderstandingDiagram
import com.lessplain.explore.materials.browseLocations
import com.lessplain.ide.UnderstandingService
import com.lessplain.model.*
import com.lessplain.model.graph.GraphCluster
import com.lessplain.model.withMappedEvidence
import com.lessplain.storage.search.GraphReferenceTarget
import com.lessplain.storage.search.MaterialSummary
import com.lessplain.storage.search.materialsUnder
import java.awt.BorderLayout
import java.nio.file.Path
import javax.swing.*

/** 原生项目树中的按需入口；未分析目录仍由项目树展示。 */
class ProjectMaterialsAction : DumbAwareAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT
    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible = e.project?.basePath != null
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val service = project.getService(UnderstandingService::class.java)
        val root = Path.of(project.basePath ?: return)
        val selected = e.getData(CommonDataKeys.VIRTUAL_FILE)?.takeIf { it.isInLocalFileSystem }
            ?.toNioPath()?.takeIf { it.startsWith(root) } ?: root
        val scope = root.relativize(selected).toString().replace('\\', '/')
        service.readBackground({ service.repository.materialsUnder(scope) }) { result ->
            result.onSuccess { showChooser(service, it, scope) }
                .onFailure { service.contentActions.notifyQuestionCopy(it.message.orEmpty(), true) }
        }
    }

    private fun showChooser(service: UnderstandingService, records: List<MaterialSummary>, scope: String) {
        val field = JTextField()
        lateinit var popup: com.intellij.openapi.ui.popup.JBPopup
        val content = materialChooser(records, field, { id ->
            popup.cancel()
            service.openGraphReference(GraphReferenceTarget(id))
        }, {
            popup.cancel()
            service.browseLocations(scope)
        }) { picked ->
            popup.cancel()
            service.readBackground({ picked.map { summary ->
                service.repository.getRecord(summary.id).also { require(it.revision == summary.revision) { "材料已更新，请重新选择" } }
            } }) { result ->
                result.onSuccess { showComposition(service, it) }
                    .onFailure { service.contentActions.notifyQuestionCopy(it.message.orEmpty(), true) }
            }
        }
        popup = JBPopupFactory.getInstance().createComponentPopupBuilder(content, field)
            .setTitle("Lessplain   ·   ${scope.ifBlank { "项目材料" }}").setResizable(true).setRequestFocus(true).createPopup()
        popup.showCenteredInCurrentWindow(service.project)
    }

    private fun showComposition(service: UnderstandingService, records: List<UnderstandingRecord>) {
        val view = composeRecords(records)
        val diagram = createUnderstandingDiagram(view.record)
        val panel = JPanel(BorderLayout()).apply {
            preferredSize = JBUI.size(840, 620)
            add(diagram)
            add(ReadingDock(diagram, service, true), BorderLayout.SOUTH)
        }
        val popup = JBPopupFactory.getInstance().createComponentPopupBuilder(panel, diagram)
            .setTitle("已探索范围  ·  单击节点返回原图").setResizable(true).setMovable(true).createPopup()
        diagram.onNodeSelected { id ->
            view.targets[id]?.let { target ->
                popup.cancel()
                service.openGraphReference(target)
            }
        }
        Disposer.register(popup, diagram)
        popup.showCenteredInCurrentWindow(service.project)
    }
}

internal data class Composition(val record: UnderstandingRecord, val targets: Map<String, GraphReferenceTarget>)

/** 使用图内局部命名空间。跨图只有显式、版本匹配的 citation 才会连线。 */
internal fun composeRecords(records: List<UnderstandingRecord>): Composition {
    val nodes = mutableListOf<GraphNode>()
    val edges = mutableListOf<GraphEdge>()
    val evidence = mutableListOf<Evidence>()
    val groups = mutableListOf<GraphCluster>()
    val targets = linkedMapOf<String, GraphReferenceTarget>()
    val labels = mutableMapOf<GraphCitation, String>()
    for ((i, record) in records.withIndex()) {
        fun key(id: String) = "$i/$id"
        val graph = record.graph
        for (node in graph.nodes) {
            val id = key(node.id)
            targets[id] = GraphReferenceTarget(record.id, node.id)
            labels[GraphCitation(record.id, record.revision, node.id)] = id
            nodes += node.withMappedEvidence(id, ::key)
        }
        edges += graph.edges.map { it.copy(id = key(it.id), from = key(it.from), to = key(it.to),
            evidenceIds = it.evidenceIds.map(::key)) }
        evidence += graph.evidence.map { it.copy(id = key(it.id)) }
        groups += GraphCluster("g$i", "${record.displayTitle ?: record.question} · v${record.revision}",
            graph.nodes.map { key(it.id) })
    }
    for (node in nodes) {
        val source = labels[node.citation] ?: continue
        edges += GraphEdge("citation/${node.id}", source, node.id, "dependency", summary = "引用原图证据")
    }
    val graph = UnderstandingGraph(nodes, edges, evidence, groups)
    return Composition(UnderstandingRecord("view", 1, null, null, "${records.size} 个问题", "", null, graph, 0), targets)
}

/** 保留原问题和版本，选择后才读取图内容。 */
internal fun materialChooser(
    records: List<MaterialSummary>, field: JTextField, openRecord: (String) -> Unit,
    byRole: () -> Unit, compose: (List<MaterialSummary>) -> Unit,
): JPanel {
    val model = DefaultListModel<String>()
    val list = rows(model).apply { selectionMode = ListSelectionModel.MULTIPLE_INTERVAL_SELECTION }
    var filtered = records
    val content = JPanel(BorderLayout(4, 4))
    fun go() {
        filtered.getOrNull(list.selectedIndex)?.let { openRecord(it.id) }
    }
    val open = button("打开问题") { go() }
    val combine = button("组合查看") { compose(list.selectedIndices.map(filtered::get)) }
    fun refresh() {
        combine.isEnabled = list.selectedIndices.size > 1
        open.isEnabled = list.selectedIndex >= 0
    }
    list.open(::go)
    list.addListSelectionListener { refresh() }
    fun search() {
        filtered = records.filter { r ->
            val q = field.text.trim()
            r.title.contains(q, true) || r.labels.contains(q, true)
        }
        model.clear()
        model.addAll(filtered.map { "${it.title}   ·   v${it.revision}   ·   ${it.count} 个相关节点" })
        if (filtered.isNotEmpty()) list.selectedIndex = 0
        refresh()
    }
    field.onText(::search)
    field.addActionListener { go() }
    search()
    return content.apply {
        preferredSize = JBUI.size(500, 310)
        border = JBUI.Borders.empty(8)
        add(field, BorderLayout.NORTH)
        add(scroller(list))
        add(row(label(if (records.isEmpty()) "暂无记录" else "多选问题可组合查看"), button("按职责", action = byRole), open, combine), BorderLayout.SOUTH)
    }
}
