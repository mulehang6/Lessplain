package com.lessplain.explore

import com.google.gson.Gson
import com.intellij.icons.AllIcons
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.util.ui.JBUI
import com.lessplain.diagram.UnderstandingDiagram
import com.lessplain.diagram.interaction.focusCluster
import com.lessplain.ide.UnderstandingService
import com.lessplain.model.sourceAnchor
import java.awt.*
import java.awt.datatransfer.StringSelection
import java.awt.event.*
import java.nio.file.Files
import javax.swing.*

/** 同一画布只展开一个任务。切任务撤销后台读取和临时图层，保留静态图与阅读位置。 */
internal class ReadingDock(
    val diagram: UnderstandingDiagram,
    val service: UnderstandingService,
    private val combined: Boolean,
    references: Map<String, com.lessplain.storage.GraphReferenceTarget>,
) : JPanel(BorderLayout()) {
    val project get() = service.project
    val record get() = diagram.record
    val layers get() = diagram.layers
    private var job: AutoCloseable? = null
    private var page = ""
    private var generation = 0
    private val body = JPanel(BorderLayout(0, JBUI.scale(4))).apply {
        border = JBUI.Borders.empty(0, 6, 6, 6)
        isVisible = false
    }
    private val actions = linkedMapOf<JButton, String>()
    private val tabs = JPanel(FlowLayout(FlowLayout.LEADING, JBUI.scale(2), 0)).apply { isVisible = false }
    private val toggle = button("工具", AllIcons.General.Settings) { toggleTools() }
    private fun toggleTools() {
        tabs.isVisible = !tabs.isVisible
        clear()
    }
    var comparison: List<Change>? = null

    init {
        fun tab(label: String, icon: Icon, action: () -> Unit) {
            val b = button(label, icon) {
                val open = page != label
                clear()
                if (open) {
                    page = label
                    action()
                }
                refresh()
            }
            b.toolTipText = when (label) {
                "查找" -> "在当前图查节点、分组和路径 · Ctrl+F"
                "视角" -> "切换分组方式、折叠和小地图"
                else -> "比较两个 Git 版本，追到调用方与测试"
            }
            actions[b] = label
            tabs.add(b)
        }
        tab("查找", AllIcons.Actions.Find, ::find)
        tab("视角", AllIcons.Actions.GroupBy, ::views)
        if (!combined) {
            tab("变更", AllIcons.Actions.Diff) { revisions() }
        }
        toggle.toolTipText = "展开或收起图工具"
        add(JPanel(BorderLayout()).apply {
            add(toggle, BorderLayout.WEST)
            add(tabs, BorderLayout.CENTER)
        }, BorderLayout.NORTH)
        add(body, BorderLayout.CENTER)
        diagram.getInputMap(WHEN_FOCUSED).put(KeyStroke.getKeyStroke("ctrl F"), "lessplain-search")
        diagram.actionMap.put("lessplain-search", object : AbstractAction() {
            override fun actionPerformed(e: ActionEvent) {
                clear()
                tabs.isVisible = true
                page = "查找"
                find()
            }
        })
        getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(KeyStroke.getKeyStroke("ESCAPE"), "close")
        actionMap.put("close", object : AbstractAction() {
            override fun actionPerformed(e: ActionEvent) {
                if (page.isEmpty()) tabs.isVisible = false
                clear()
                diagram.requestFocusInWindow()
            }
        })
        val binding = com.lessplain.diagram.lesson.DiagramLessonBinding(diagram, service, references)
        val evidence = diagram.onNodeSelected { if (page == "查证据") materials(false) }
        layers.layoutChanged = { if (page == "视角") views() }
        layers.closeDock = {
            layers.layoutChanged = null
            evidence.close()
            binding.close()
            job?.close()
            generation++
        }
    }

    override fun doLayout() {
        val compact = width < JBUI.scale(if (actions.size == 3) 350 else 265)
        actions.forEach { (b, text) ->
            val name = if (compact) "" else text
            if (b.text != name) b.text = name
        }
        super.doLayout()
    }

    private fun clear() {
        page = ""
        job?.close()
        generation++
        layers.changes = emptySet()
        layers.highlightedLink = null
        body.removeAll()
        body.isVisible = false
        refresh()
    }

    private fun refresh() {
        toggle.isSelected = tabs.isVisible
        actions.forEach { (b, name) -> b.isSelected = name == page }
        revalidate()
        repaint()
        diagram.repaint()
    }

    fun showContent(center: JComponent, bottom: JComponent? = null, top: JComponent? = null) {
        body.removeAll()
        body.add(center, BorderLayout.CENTER)
        if (bottom != null) body.add(bottom, BorderLayout.SOUTH)
        if (top != null) body.add(top, BorderLayout.NORTH)
        body.isVisible = true
        refresh()
    }

    fun error(message: String) = service.contentActions.notifyQuestionCopy(message, true)

    fun <T> load(read: () -> T, success: (T) -> Unit) {
        job?.close()
        val request = ++generation
        val busy = label("正在读取…")
        if (!body.isVisible) showContent(busy)
        job = service.readBackground(read) { result ->
            if (request == generation && !diagram.disposed) {
                result.onSuccess(success).onFailure {
                    if (busy.parent == body) showContent(label(it.message ?: "读取失败"))
                    error(it.message ?: "读取失败")
                }
            }
        }
    }

    fun copy(payload: Any) {
        CopyPasteManager.getInstance().setContents(StringSelection(Gson().toJson(payload)))
        service.contentActions.notifyQuestionCopy("已复制所选证据，可交给当前 Agent", false)
    }

    fun jsonFile(read: (String) -> Unit) {
        val chooser = com.intellij.openapi.fileChooser.FileChooserDescriptor(true, false, false, false, false, false)
            .withFileFilter { it.extension.equals("json", true) }
        com.intellij.openapi.fileChooser.FileChooser.chooseFile(chooser, project, null) { file ->
            load({
                require(file.length <= 8_000_000) { "请选择 8 MB 以内的 JSON" }
                Files.readString(file.toNioPath())
            }, read)
        }
    }

    private fun find() {
        val field = JTextField()
        val graph = record.graph
        val items = graph.nodes.map { node ->
            val cluster = diagram.clusters.firstOrNull { node.id in it.nodeIds }
            node.id to listOfNotNull(node.label, cluster?.title, graph.sourceAnchor(node)?.path).joinToString("   ·   ")
        }
        val model = DefaultListModel<String>()
        val list = rows(model)
        var matches = items
        fun search() {
            matches = items.filter { it.second.contains(field.text.trim(), true) }
            model.clear()
            model.addAll(matches.map { it.second })
            list.selectedIndex = 0
        }
        fun open() {
            val id = matches.getOrNull(list.selectedIndex)?.first ?: return
            clear()
            layers.jump(id)
        }
        list.open(::open)
        field.onText(::search)
        field.addActionListener { open() }
        field.addKeyListener(object : KeyAdapter() {
            override fun keyPressed(e: KeyEvent) {
                if (e.keyCode in setOf(KeyEvent.VK_UP, KeyEvent.VK_DOWN) && matches.isNotEmpty()) {
                    list.selectedIndex = (list.selectedIndex + if (e.keyCode == KeyEvent.VK_DOWN) 1 else -1)
                        .coerceIn(matches.indices)
                    list.ensureIndexIsVisible(list.selectedIndex)
                }
            }
        })
        search()
        val locate = button("定位") { open() }
        val searchRow = if (!combined)
            row(field, locate, button("查证据") { page = "查证据"; materials(false) })
        else row(field, locate)
        showContent(scroller(list), top = searchRow)
        SwingUtilities.invokeLater { field.requestFocusInWindow() }
    }

    private fun views() {
        val groups = diagram.clusters
        val choices = groupChoices(groups, if (layers.perspective == null) record.graph.clusters else emptyList())
        val selector = JComboBox(choices.toTypedArray())
        val current = groups.firstOrNull { diagram.currentNodeId in it.nodeIds }
        selector.selectedIndex = choices.indexOfLast { it.ids == listOf(current?.id) }
        if (selector.selectedIndex < 0 && choices.isNotEmpty()) selector.selectedIndex = 0
        selector.addActionListener {
            choices.getOrNull(selector.selectedIndex)?.ids?.firstOrNull()?.let {
                layers.unfold(it)
                diagram.focusCluster(it)
            }
        }
        val map = JCheckBox("小地图", diagram.minimap.enabledByReader).apply {
            addActionListener {
                diagram.minimap.enabledByReader = isSelected
                diagram.minimap.arrange()
                diagram.repaint()
            }
        }
        val automatic = JCheckBox("缩小时折叠", layers.semanticZoom).apply {
            addActionListener { layers.semanticZoom = isSelected; layers.reset() }
        }
        val modes = buttons(*listOf("原图", "目录", "文件", "流程角色").map { name ->
            button(name) { layers.regroup(name) }.apply { isSelected = name == layers.mode }
        }.toTypedArray())
        val fold = button("折叠") { choices.getOrNull(selector.selectedIndex)?.ids?.forEach(layers::fold) }
        val expand = button("展开") { choices.getOrNull(selector.selectedIndex)?.ids?.forEach(layers::unfold) }
        expand.isEnabled = groups.isNotEmpty()
        fold.isEnabled = groups.isNotEmpty()
        val links = button("跨组连线") {
            connections(choices.getOrNull(selector.selectedIndex)?.ids.orEmpty(), ::views)
        }.apply {
            isEnabled = diagram.layout.connections.isNotEmpty()
            toolTipText = "选择一条连线，查看两端的分组与源码节点"
        }
        showContent(row(selector, fold, expand, button("全部展开") {
            automatic.isSelected = false
            layers.expandAll()
        }), buttons(links, map, automatic), modes)
    }
}
