package com.lessplain.tutorial

import com.intellij.openapi.Disposable
import com.intellij.openapi.project.Project
import com.lessplain.storage.TutorialReferenceKind
import com.lessplain.storage.TutorialReferenceTarget
import com.lessplain.ui.showMaterialReferences
import com.lessplain.ui.PopupUi
import com.lessplain.ui.ListSelectionPanel
import com.intellij.ui.SearchTextField
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import java.awt.BorderLayout
import java.awt.Component
import java.awt.Dimension
import java.awt.Point
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.AbstractAction
import javax.swing.DefaultListModel
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.KeyStroke
import javax.swing.ListCellRenderer
import javax.swing.ScrollPaneConstants
import javax.swing.ToolTipManager
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener

/** 持续存活的教程目录页；搜索结果不覆盖普通目录的浏览位置。 */
internal class TutorialLibrary(project: Project, private val pick: ((TutorialReferenceTarget) -> Unit)? = null, private val removeReference: ((TutorialReferenceTarget) -> Unit)? = null) : JPanel(BorderLayout(0, JBUI.scale(8))), Disposable {
    private val service = project.getService(TutorialService::class.java)
    private val handoff = if (pick == null) project.getService(com.lessplain.ide.UnifiedPendingHandoff::class.java) else null
    private val pendingButton = javax.swing.JButton().apply {
        addActionListener { handoff?.let { com.lessplain.ui.showUnifiedPending(this, it) } }
    }
    private val pendingSubscription = handoff?.subscribe {
        pendingButton.text = "待发清单（${handoff.items.size}）"
        pendingButton.isEnabled = handoff.items.isNotEmpty()
    }
    val search = SearchTextField()
    val composition = com.lessplain.ui.EditorComposition()
    private val model = DefaultListModel<TutorialRecord>()
    val list = object : JBList<TutorialRecord>(model) {
        override fun getScrollableTracksViewportWidth() = true
        override fun locationToIndex(location: Point?): Int {
            if (location == null) return -1
            val index = super.locationToIndex(location)
            return if (index >= 0 && getCellBounds(index, index)?.contains(location) == true) index else -1
        }
        override fun getToolTipText(event: MouseEvent): String? = cellAt(event.point)?.let { index ->
            val record = this@TutorialLibrary.model[index]
            referenceTooltip(record.title, isLinked(record), catalog.linkedSteps(record.id),
                if (pick == null) paths(record) else null)
        }
    }
    var opened: () -> Unit = {}
    var onReferenceSelectionChanged: () -> Unit = {}
    private var hoveredIndex = -1
    private var mouseActive = false
    internal val activeIndex: Int get() = if (mouseActive) hoveredIndex else list.selectedIndex
    private val subscription = service.onChanged { refresh() }
    private val session = if (pick == null) service.catalogSession else TutorialCatalogSession({ null }, {})
    private val catalog = TutorialCatalogTree(service, session, pick, removeReference) { opened() }
    var onStepSelected: (String, String) -> Unit
        get() = catalog.onStepSelected
        set(value) { catalog.onStepSelected = value }
    private val graphs = project.getService(com.lessplain.ide.UnderstandingService::class.java)
    private var unread = emptyList<com.lessplain.ide.PendingResult>()
    private val inboxSubscription = if (pick == null) graphs.onChanged(::refreshUnread) else null
    private fun refreshUnread() {
        unread = graphs.resultInbox.pending().filter { it.tutorialId != null }
        catalog.setUnread(unread)
        list.repaint()
    }

    private var linkedTargets: Set<TutorialReferenceTarget> = emptySet()
    private val pages = java.awt.CardLayout()
    private val results = JPanel(pages)
    private var catalogVisible = false

    init {
        if (pick == null) refreshUnread()
        preferredSize = JBUI.size(520, 400)
        border = JBUI.Borders.empty(PopupUi.PADDING)
        search.textEditor.emptyText.text = "搜索教程标题或正文"
        search.textEditor.addInputMethodListener(object : java.awt.event.InputMethodListener {
            override fun inputMethodTextChanged(event: java.awt.event.InputMethodEvent) {
                val text = event.text
                composition.changed(if (text == null) 0 else text.endIndex - text.beginIndex, event.committedCharacterCount)
            }
            override fun caretPositionChanged(event: java.awt.event.InputMethodEvent) = Unit
        })
        add(JPanel(BorderLayout(JBUI.scale(8), 0)).apply {
            add(search, BorderLayout.CENTER)
            if (handoff != null) add(pendingButton, BorderLayout.EAST)
        }, BorderLayout.NORTH)
        val searchScroll = JBScrollPane(list, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED, ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER).apply {
            border = JBUI.Borders.empty()
            viewportBorder = null
        }
        results.add(searchScroll, "list")
        results.add(catalog, "catalog")
        add(results, BorderLayout.CENTER)
        // 只使用按当前鼠标位置取值的普通提示，避免平台扩展行提示继续绑定旧选择。
        list.setExpandableItemsEnabled(false)
        list.fixedCellHeight = UIUtil.getLabelFont().size * (if (pick == null) 2 else 1) + JBUI.scale(20)
        list.cellRenderer = ListCellRenderer { owner, value, index, _, _ ->
            val selected = index == activeIndex
            ListSelectionPanel(owner.background, owner.selectionBackground.takeIf { selected }).apply {
                layout = BorderLayout(0, JBUI.scale(3))
                border = javax.swing.BorderFactory.createEmptyBorder(JBUI.scale(7), JBUI.scale(10), JBUI.scale(7),
                    JBUI.scale(10) + scrollbarGutterWidth(searchScroll))
                preferredSize = Dimension(1, list.fixedCellHeight)
                add(JLabel(value.title).apply {
                    putClientProperty("html.disable", true)
                    font = UIUtil.getLabelFont().deriveFont(java.awt.Font.BOLD)
                    foreground = if (selected) owner.selectionForeground else owner.foreground
                }, if (pick == null) BorderLayout.NORTH else BorderLayout.CENTER)
                val hasUnread = unread.any { it.tutorialId == value.id }
                if (pick != null || linkedTargets.isNotEmpty() || hasUnread) {
                    add(TutorialReferenceBadges().apply {
                        update(isLinked(value), catalog.linkedSteps(value.id).size, owner.font,
                            if (selected) owner.selectionForeground else owner.foreground, hasUnread)
                    }, BorderLayout.EAST)
                }
                if (pick == null) add(JLabel(paths(value)).apply {
                    font = UIUtil.getLabelFont()
                    foreground = if (selected) owner.selectionForeground else UIUtil.getLabelDisabledForeground()
                }, BorderLayout.CENTER)
            }
        }
        com.lessplain.ui.installNativeMenu(list) {
            val record = list.selectedValue ?: return@installNativeMenu emptyList()
            val target = TutorialReferenceTarget(TutorialReferenceKind.FILE, record.id)
            if (pick != null) {
                if (removeReference != null && target in linkedTargets) listOf(com.lessplain.ui.NativeMenuItem("移除引用") { removeReference.invoke(target) })
                else emptyList()
            } else {
                val references = com.lessplain.ui.NativeMenuItem("图节点引用…") {
                    showMaterialReferences(service.project, list, list.getCellBounds(list.selectedIndex, list.selectedIndex)?.location, target)
                }
                tutorialFileMenu(service, catalogItem(record), record, references)
            }
        }
        if (pick == null) installCatalogClipboardKeys(list, service,
            selected = { list.selectedValue?.let(::catalogItem) }, pasteTarget = { list.selectedValue?.let(::catalogItem)?.parentId })
        ToolTipManager.sharedInstance().registerComponent(list)
        list.addMouseListener(object : MouseAdapter() {
            override fun mouseExited(event: MouseEvent) { hoverAt(null) }
            override fun mousePressed(event: MouseEvent) {
                if (event.button == MouseEvent.BUTTON3) list.selectedIndex = cellAt(event.point) ?: -1
            }
            override fun mouseClicked(event: MouseEvent) {
                if (event.button == MouseEvent.BUTTON1) cellAt(event.point)?.let {
                    list.selectedIndex = it
                    if (event.clickCount == 2) open()
                }
            }
        })
        list.addMouseMotionListener(object : java.awt.event.MouseMotionAdapter() {
            override fun mouseMoved(event: MouseEvent) { hoverAt(event.point) }
        })
        list.addListSelectionListener {
            list.repaint()
            if (!catalogVisible && !it.valueIsAdjusting) onReferenceSelectionChanged()
        }
        catalog.tree.addTreeSelectionListener { if (catalogVisible) onReferenceSelectionChanged() }
        list.addKeyListener(object : java.awt.event.KeyAdapter() {
            override fun keyPressed(event: java.awt.event.KeyEvent) { mouseActive = false; list.repaint() }
        })
        list.inputMap.put(KeyStroke.getKeyStroke("ENTER"), "open")
        list.actionMap.put("open", object : AbstractAction() { override fun actionPerformed(event: java.awt.event.ActionEvent) = open() })
        search.textEditor.addActionListener { mouseActive = false; open() }
        listOf("DOWN" to 1, "UP" to -1).forEach { (key, delta) ->
            search.textEditor.inputMap.put(KeyStroke.getKeyStroke(key), "catalog.$key")
            search.textEditor.actionMap.put("catalog.$key", object : AbstractAction() {
                override fun actionPerformed(event: java.awt.event.ActionEvent) {
                    mouseActive = false
                    if (catalogVisible) catalog.moveSelection(delta)
                    else if (!model.isEmpty) {
                        list.selectedIndex = (list.selectedIndex + delta).coerceIn(0, model.size - 1)
                        list.ensureIndexIsVisible(list.selectedIndex)
                    }
                    list.repaint()
                }
            })
        }
        search.addDocumentListener(object : DocumentListener {
            private fun changed() { session.search = search.text; refresh(rebuildCatalog = false) }
            override fun insertUpdate(event: DocumentEvent) = changed()
            override fun removeUpdate(event: DocumentEvent) = changed()
            override fun changedUpdate(event: DocumentEvent) = changed()
        })
        search.text = session.search
        refresh()
    }
    fun cellAt(point: Point): Int? = list.locationToIndex(point).takeIf { it >= 0 && list.getCellBounds(it, it)?.contains(point) == true }
    private fun hoverAt(point: Point?) {
        mouseActive = true
        val next = point?.let(::cellAt) ?: -1
        if (hoveredIndex != next) {
            // 跨行先结束旧提示，再交给当前行重建。
            ToolTipManager.sharedInstance().mouseExited(MouseEvent(list, MouseEvent.MOUSE_EXITED, System.currentTimeMillis(), 0, -1, -1, 0, false))
            hoveredIndex = next
            if (point != null && next >= 0) ToolTipManager.sharedInstance().mouseMoved(MouseEvent(list, MouseEvent.MOUSE_MOVED, System.currentTimeMillis(), 0, point.x, point.y, 0, false))
        }
        list.repaint()
    }
    private fun paths(record: TutorialRecord) = record.sourceIds.map { service.store.source(it).path }.distinct().joinToString().ifBlank { "独立学习文档" }
    private fun open() {
        if (catalogVisible) catalog.openSelection()
        else list.selectedValue?.let {
            if (pick == null) service.attempt {
                saveViewport()
                val result = unread.filter { result -> result.tutorialId == it.id }.maxByOrNull { result -> result.createdAt }
                if (result != null) service.navigation.openResult(result) else service.navigation.openInPanel(it.id)
                opened()
            }
            else pick.invoke(TutorialReferenceTarget(TutorialReferenceKind.FILE, it.id))
        }
    }
    private fun refresh(rebuildCatalog: Boolean = true) {
        val selected = list.selectedValue?.id
        val previous = list.selectedIndex
        hoveredIndex = -1
        val records = service.store.list()
        model.clear()
        records.filter { it.title.contains(search.text, true) || it.markdown.contains(search.text, true) }.sortedByDescending { it.createdAt }.forEach(model::addElement)
        list.selectedIndex = (0 until model.size).find { model[it].id == selected } ?: previous.coerceAtMost(model.size - 1)
        if (search.text.isBlank() || (pick != null || linkedTargets.isNotEmpty()) && rebuildCatalog) catalog.refresh(records)
        catalogVisible = search.text.isBlank()
        pages.show(results, if (catalogVisible) "catalog" else "list")
        onReferenceSelectionChanged()
    }
    fun setLinkedTargets(targets: Set<TutorialReferenceTarget>, expandMatches: Boolean = false) {
        if (linkedTargets == targets) return
        val needCatalog = targets.isNotEmpty() && linkedTargets.isEmpty() && !catalogVisible && pick == null
        linkedTargets = targets
        if (needCatalog) catalog.refresh(service.store.list())
        catalog.setLinkedTargets(targets, expandMatches)
        list.repaint()
    }

    fun scrollToFirstReference(targets: Set<TutorialReferenceTarget>) {
        if (catalogVisible) catalog.scrollToFirstReference(targets)
    }

    fun selectedReferences(): Set<TutorialReferenceTarget>? = if (catalogVisible) catalog.selectedReferences()
        else list.selectedValue?.let { setOf(TutorialReferenceTarget(TutorialReferenceKind.FILE, it.id)) }

    private fun isLinked(record: TutorialRecord) =
        TutorialReferenceTarget(TutorialReferenceKind.FILE, record.id) in linkedTargets

    private fun catalogItem(record: TutorialRecord): CatalogItem =
        service.catalog.snapshot().firstOrNull { it.tutorialId == record.id }
            ?: CatalogItem("unfiled:${record.id}", null, record.title, record.id)

    fun revealReference(target: TutorialReferenceTarget) {
        search.text = ""
        catalog.revealReference(target)
    }

    fun selectReference(target: TutorialReferenceTarget) {
        search.text = ""
        catalog.selectReference(target)
    }

    fun saveViewport() { if (catalogVisible) catalog.saveViewport() }
    fun restoreViewport() { if (catalogVisible) catalog.restoreViewport() }
    override fun dispose() { saveViewport(); catalog.close(); subscription.close(); pendingSubscription?.close(); inboxSubscription?.close(); ToolTipManager.sharedInstance().unregisterComponent(list) }
}
