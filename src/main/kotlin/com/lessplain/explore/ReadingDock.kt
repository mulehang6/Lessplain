package com.lessplain.explore

import com.google.gson.Gson
import com.intellij.icons.AllIcons
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.JBUI
import com.lessplain.diagram.UnderstandingDiagram
import com.lessplain.ide.UnderstandingService
import com.lessplain.ide.uiRead
import com.lessplain.model.sourceAnchor
import com.lessplain.ui.components.UnderstandingUiStyle as Theme
import java.awt.*
import java.awt.datatransfer.StringSelection
import java.awt.event.*
import java.nio.file.Files
import javax.swing.*
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener

/** 同一画布只展开一个任务。切任务撤销后台读取和临时图层，保留静态图与阅读位置。 */
internal class ReadingDock(
    val diagram: UnderstandingDiagram,
    val service: UnderstandingService,
    combined: Boolean,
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
    private val bar = JPanel(FlowLayout(FlowLayout.LEADING, JBUI.scale(3), JBUI.scale(4)))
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
                "证据" -> "按当前节点找依据，核验后带入新问题"
                else -> "比较两个 Git 版本，追到调用方与测试"
            }
            actions[b] = label
            bar.add(b)
        }
        tab("查找", AllIcons.Actions.Find, ::find)
        tab("视角", AllIcons.Actions.GroupBy, ::views)
        if (!combined) {
            tab("证据", com.lessplain.diagram.render.GraphControlIcon(com.lessplain.diagram.render.GraphControlIconKind.REFERENCE)) { materials(false) }
            tab("变更", AllIcons.Actions.Diff) { revisions() }
        }
        add(bar, BorderLayout.NORTH)
        add(body, BorderLayout.CENTER)
        diagram.getInputMap(WHEN_FOCUSED).put(KeyStroke.getKeyStroke("ctrl F"), "lessplain-search")
        diagram.actionMap.put("lessplain-search", object : AbstractAction() {
            override fun actionPerformed(e: ActionEvent) {
                clear()
                page = "查找"
                find()
            }
        })
        getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(KeyStroke.getKeyStroke("ESCAPE"), "close")
        actionMap.put("close", object : AbstractAction() {
            override fun actionPerformed(e: ActionEvent) {
                clear()
                diagram.requestFocusInWindow()
            }
        })
        val subscription = diagram.onNodeSelected {
            if (page == "证据") materials(false)
        }
        layers.closeDock = { subscription.close(); job?.close(); generation++ }
    }

    override fun doLayout() {
        val compact = width < JBUI.scale(if (actions.size == 4) 320 else 168)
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
        showContent(scroller(list), top = row(field, button("定位") { open() }))
        SwingUtilities.invokeLater { field.requestFocusInWindow() }
    }

    private fun views() {
        val groups = diagram.clusters
        val choices = groupChoices(groups, if (layers.perspective == null) record.graph.clusters else emptyList())
        val selector = JComboBox(choices.map { it.title }.toTypedArray())
        val current = groups.firstOrNull { diagram.currentNodeId in it.nodeIds }
        selector.selectedIndex = choices.indexOfLast { it.ids == listOf(current?.id) }
        if (selector.selectedIndex < 0 && choices.isNotEmpty()) selector.selectedIndex = 0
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
            button(name) { layers.regroup(name); clear() }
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
            layers.semanticZoom = false
            automatic.isSelected = false
            layers.reset()
        }), buttons(links, map, automatic), modes)
    }
}


internal fun JTextField.onText(change: () -> Unit) {
    document.addDocumentListener(object : DocumentListener {
        override fun insertUpdate(e: DocumentEvent) = change()
        override fun removeUpdate(e: DocumentEvent) = change()
        override fun changedUpdate(e: DocumentEvent) = change()
    })
}

internal fun button(text: String, icon: Icon? = null, action: () -> Unit) = object : JButton(text, icon) {
    private var rollover = 0f
    private val fade = Timer(16) { event ->
        val target = if (model.isRollover) 1f else 0f
        rollover = (rollover + if (target > rollover) 0.16f else -0.16f).coerceIn(0f, 1f)
        if (rollover == target || !isShowing) (event.source as Timer).stop()
        repaint()
    }

    init {
        isRolloverEnabled = true
        model.addChangeListener {
            val target = if (model.isRollover) 1f else 0f
            if (!isShowing || java.lang.Boolean.getBoolean("lessplain.reduceMotion")) {
                fade.stop()
                rollover = target
            } else if (rollover != target) fade.start() else fade.stop()
        }
        isOpaque = false
        isContentAreaFilled = false
        isBorderPainted = false
        border = JBUI.Borders.empty(5, 7)
        toolTipText = text
        getAccessibleContext().accessibleName = text
        cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        addActionListener { uiRead(action) }
    }

    override fun removeNotify() {
        fade.stop()
        rollover = 0f
        super.removeNotify()
    }

    override fun paintComponent(g: Graphics) {
        val gg = g.create() as Graphics2D
        try {
            gg.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            gg.color = when {
                model.isPressed -> Theme.controlPressed
                model.isSelected -> Theme.listSelection
                else -> Theme.controlHover
            }
            if (!isSelected && !model.isPressed && !isFocusOwner)
                gg.composite = AlphaComposite.SrcOver.derive(rollover)
            gg.fillRoundRect(0, 0, width, height, Theme.CONTROL_ARC, Theme.CONTROL_ARC)
            if (isFocusOwner) {
                gg.color = Theme.accent
                gg.drawRoundRect(0, 0, width - 1, height - 1, Theme.CONTROL_ARC, Theme.CONTROL_ARC)
            }
        } finally {
            gg.dispose()
        }
        super.paintComponent(g)
    }
}

internal fun buttons(vararg controls: Component) = DockButtons(controls.toList())

internal fun row(fill: Component, vararg controls: Component) = object : JPanel(null) {
    private val actions = buttons(*controls)
    init {
        add(fill)
        add(actions)
    }

    override fun getPreferredSize() = Dimension(JBUI.scale(240),
        maxOf(fill.preferredSize.height, actions.preferredSize.height))

    override fun doLayout() {
        val minimum = minOf(width / 3, JBUI.scale(100))
        val w = actions.preferredSize.width.coerceAtMost((width - minimum).coerceAtLeast(0))
        fill.setBounds(0, 0, (width - w - 4).coerceAtLeast(0), height)
        actions.setBounds(width - w, 0, w, height)
    }
}

internal fun label(text: String) = JLabel().apply {
    putClientProperty("html.disable", true)
    this.text = text
    toolTipText = com.intellij.openapi.util.text.HtmlChunk.text(text).toString()
    border = JBUI.Borders.empty(4, 6)
}

internal fun rows(model: DefaultListModel<String>) = JBList(model).apply {
    selectionMode = ListSelectionModel.SINGLE_SELECTION
    visibleRowCount = 3
    fixedCellHeight = JBUI.scale(26)
    cellRenderer = object : DefaultListCellRenderer() {
        init { putClientProperty("html.disable", true) }
        override fun getListCellRendererComponent(list: JList<*>, value: Any?, index: Int, selected: Boolean, focus: Boolean): Component {
            super.getListCellRendererComponent(list, value, index, selected, focus)
            border = JBUI.Borders.empty(0, 8)
            toolTipText = com.intellij.openapi.util.text.HtmlChunk.text(value.toString()).toString()
            return this
        }
    }
}

internal fun rows(items: List<String>) = rows(DefaultListModel<String>().apply { addAll(items) }).apply {
    if (items.isNotEmpty()) selectedIndex = 0
}

internal fun JList<*>.open(action: () -> Unit) {
    addMouseListener(object : MouseAdapter() {
        override fun mouseClicked(e: MouseEvent) {
            if (e.clickCount == 2 && SwingUtilities.isLeftMouseButton(e)) uiRead(action)
        }
    })
    inputMap.put(KeyStroke.getKeyStroke("ENTER"), "open")
    actionMap.put("open", object : AbstractAction() {
        override fun actionPerformed(e: ActionEvent) = uiRead(action)
    })
}

internal fun scroller(component: JComponent) = JBScrollPane(component).apply {
    preferredSize = JBUI.size(240, 90)
}
