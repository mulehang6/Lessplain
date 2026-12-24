package com.lessplain.explore

import com.google.gson.Gson
import com.intellij.icons.AllIcons
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.util.ui.JBUI
import com.lessplain.diagram.CanvasLayers
import com.lessplain.diagram.UnderstandingDiagram
import com.lessplain.diagram.interaction.selectUnderstandingNode
import com.lessplain.explore.changes.Change
import com.lessplain.ide.UnderstandingService
import com.lessplain.ui.components.UnderstandingUiStyle as Theme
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
) : JPanel(BorderLayout()) {
    val project get() = service.project
    val record get() = diagram.record
    val layers get() = diagram.layers
    private var job: AutoCloseable? = null
    private var page = ""
    private var generation = 0
    private val body = JPanel(BorderLayout(0, JBUI.scale(4))).apply {
        border = JBUI.Borders.empty(6, 6, 6, 6)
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
            val b = button(label, icon, DockStyle.TAB) {
                val open = page != label
                clear()
                if (open) {
                    page = label
                    action()
                }
                refresh()
            }
            b.toolTipText = when (label) {
                "视角" -> "切换分组方式、折叠和小地图"
                else -> "比较两个 Git 版本，追到调用方与测试"
            }
            actions[b] = label
            tabs.add(b)
        }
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
        getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(KeyStroke.getKeyStroke("ESCAPE"), "close")
        actionMap.put("close", object : AbstractAction() {
            override fun actionPerformed(e: ActionEvent) {
                if (page.isEmpty()) tabs.isVisible = false
                clear()
                diagram.requestFocusInWindow()
            }
        })
        if (!combined) layers.openEvidence = { id ->
            clear()
            diagram.selectUnderstandingNode(id)
            tabs.isVisible = true
            page = "查证据"
            materials(false)
        }
        val evidence = diagram.onNodeSelected { if (page == "查证据") materials(false) }
        layers.layoutChanged = { if (page == "视角") views() }
        layers.closeDock = {
            layers.layoutChanged = null
            layers.openEvidence = null
            evidence.close()
            job?.close()
            generation++
        }
    }

    override fun doLayout() {
        val compact = width < JBUI.scale(if (actions.size == 2) 265 else 180)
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
        toggle.toolTipText = if (tabs.isVisible) "收起图工具" else "展开图工具"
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

    private fun views() {
        val groups = diagram.clusters
        val map = JCheckBox("小地图", diagram.minimap.enabledByReader).apply {
            addActionListener {
                diagram.minimap.enabledByReader = isSelected
                diagram.minimap.arrange()
                diagram.repaint()
            }
        }
        val automatic = JCheckBox("缩小时折叠", layers.semanticZoom).apply {
            addActionListener { layers.semanticZoom = isSelected }
        }
        val modes = object : JPanel(GridLayout(1, CanvasLayers.modes.size)) {
            init {
                isOpaque = false
                border = JBUI.Borders.empty(2)
            }

            override fun paintComponent(g: Graphics) {
                val copy = g.create() as Graphics2D
                try {
                    copy.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                    copy.color = Theme.group
                    copy.fillRoundRect(0, 0, width, height, Theme.NODE_ARC, Theme.NODE_ARC)
                } finally { copy.dispose() }
            }
        }
        for (name in CanvasLayers.modes) {
            modes.add(button(name, style = DockStyle.MODE) {
                layers.regroup(name)
                modes.components.filterIsInstance<JButton>().forEach { it.isSelected = it.text == layers.mode }
            }.apply {
                isSelected = name == layers.mode
                border = JBUI.Borders.empty(5, 3)
                if (name == CanvasLayers.DEFAULT_MODE) toolTipText = "按讲解中安排的阅读阶段分组"
            })
        }
        val foldAll = button("全部收起") { layers.foldAll() }
        val expandAll = button("全部展开") {
            automatic.isSelected = false
            layers.expandAll()
        }
        foldAll.isEnabled = groups.isNotEmpty()
        expandAll.isEnabled = groups.isNotEmpty()
        val links = button("跨组连线") {
            val current = diagram.clusters.firstOrNull { diagram.currentNodeId in it.nodeIds }
            connections(listOfNotNull(current?.id), ::views)
        }.apply {
            isEnabled = diagram.layout.connections.isNotEmpty()
            toolTipText = "列出当前节点所在分组的出入连线，可查看全线或跳到起点、终点"
        }
        showContent(buttons(foldAll, expandAll, links), buttons(map, automatic), modes)
    }
}
