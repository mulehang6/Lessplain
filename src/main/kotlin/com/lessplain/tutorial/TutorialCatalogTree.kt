package com.lessplain.tutorial

import com.intellij.openapi.ui.Messages
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.render.RenderingUtil
import com.intellij.ui.tree.TreePathBackgroundSupplier
import com.intellij.ui.treeStructure.Tree
import com.intellij.util.ui.tree.TreeUtil
import com.lessplain.storage.TutorialReferenceKind
import com.lessplain.storage.TutorialReferenceTarget
import com.lessplain.ui.showMaterialReferences
import com.lessplain.ui.NativeMenuItem
import com.lessplain.ui.installNativeMenu
import java.awt.BorderLayout
import java.awt.Color
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.AbstractAction
import javax.swing.JPanel
import javax.swing.JTree
import javax.swing.KeyStroke
import javax.swing.tree.DefaultMutableTreeNode
import javax.swing.tree.DefaultTreeModel
import javax.swing.tree.TreePath
import javax.swing.SwingUtilities
import javax.swing.event.TreeExpansionEvent
import javax.swing.event.TreeExpansionListener

/** 目录、教程文件及其步骤和追问共用一棵树；结构节点不写入目录组织。 */
internal class TutorialCatalogTree(
    private val service: TutorialService,
    private val session: TutorialCatalogSession = service.catalogSession,
    private val pick: ((TutorialReferenceTarget) -> Unit)? = null,
    private val removeReference: ((TutorialReferenceTarget) -> Unit)? = null,
    private val opened: () -> Unit,
) : JPanel(BorderLayout()), AutoCloseable {
    private data class Row(val item: CatalogItem, val record: TutorialRecord?, val point: TutorialOutlineEntry? = null) {
        val key get() = point?.let { "${item.id}/step/${it.id}" } ?: item.id
        override fun toString(): String = point?.label ?: record?.title ?: item.title
        fun referenceTarget(): TutorialReferenceTarget = when {
            record == null -> TutorialReferenceTarget(TutorialReferenceKind.FOLDER, item.id)
            point == null -> TutorialReferenceTarget(TutorialReferenceKind.FILE, record.id)
            else -> TutorialReferenceTarget(TutorialReferenceKind.STEP, record.id, point.id)
        }
    }
    private val root = DefaultMutableTreeNode("教程")
    private var hoveredPath: TreePath? = null
    val tree: Tree = object : Tree(DefaultTreeModel(root)), TreePathBackgroundSupplier {
        override fun getScrollableTracksViewportWidth() = true

        override fun getToolTipText(event: MouseEvent): String? {
            val path = getPathForLocation(event.x, event.y) ?: return null
            val node = path.lastPathComponent as DefaultMutableTreeNode
            return referenceTooltip(path.path.drop(1).joinToString(" / "), node.isLinked(),
                if (isExpanded(path)) emptyList() else descendantReferences[node]?.values.orEmpty())
        }

        override fun getPathBackground(path: TreePath, row: Int): Color? =
            if (path == hoveredPath) RenderingUtil.getHoverBackground(this) else null
    }.apply { isRootVisible = false; showsRootHandles = true; toggleClickCount = 0 }
    private val hoverListener = object : MouseAdapter() {
        override fun mouseEntered(event: MouseEvent) = mouseMoved(event)
        override fun mouseMoved(event: MouseEvent) = hover(TreeUtil.getPathForLocation(tree, event.x, event.y))
        override fun mouseExited(event: MouseEvent) = hover(null)
    }
    internal val scroll = JBScrollPane(tree).apply { horizontalScrollBarPolicy = javax.swing.ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER }
    private var linkedTargets: Set<TutorialReferenceTarget> = emptySet()
    private var unread = emptyMap<String, Set<String?>>()
    private val hiddenUnread = mutableMapOf<DefaultMutableTreeNode, Int>()

    fun setUnread(results: List<com.lessplain.ide.PendingResult>) {
        val next = results.filter { it.tutorialId != null }.groupBy { requireNotNull(it.tutorialId) }
            .mapValues { (_, items) -> items.flatMapTo(linkedSetOf()) { it.unreadTutorialRows() } }
        if (unread == next) return
        unread = next
        updateUnreadCounts()
        tree.repaint()
    }

    private fun Row.isUnread(): Boolean = record?.let { point?.id in unread[it.id].orEmpty() } == true

    private fun updateUnreadCounts() {
        hiddenUnread.clear()
        for (node in root.postorderEnumeration().asSequence().filterIsInstance<DefaultMutableTreeNode>()) {
            val count = hiddenUnread[node] ?: 0
            val parent = node.parent as? DefaultMutableTreeNode ?: continue
            hiddenUnread[parent] = (hiddenUnread[parent] ?: 0) + count + if ((node.userObject as? Row)?.isUnread() == true) 1 else 0
        }
    }
    private val descendantReferences = mutableMapOf<DefaultMutableTreeNode, MutableMap<TutorialReferenceTarget, String>>()
    private val fileReferences = mutableMapOf<String, Collection<String>>()
    private val catalog get() = service.catalog
    private var refreshing = false
    private var restoringViewport = false
    private var closed = false
    private var searching = false
    private var restoreGeneration = 0
    var onStepSelected: (String, String) -> Unit = { _, _ -> }
    private val reading = TutorialCatalogReading(service, { id -> selected()?.item?.takeIf { it.tutorialId == id }?.id }) { id, step, entryId ->
        val node = root.preorderEnumeration().toList().filterIsInstance<DefaultMutableTreeNode>().firstOrNull {
            val row = it.userObject as? Row
            row?.record?.id == id && row.point?.id == step && (entryId == null || row.item.id == entryId)
        }
        if (node != null) {
            restoreGeneration++
            restoringViewport = false
            refreshing = true
            try { tree.selectionPath = TreePath(node.path); tree.scrollPathToVisible(TreePath(node.path)) }
            finally { refreshing = false }
            if (!searching) session.save(session.state.copy(selected = (node.userObject as Row).key))
        }
        onStepSelected(id, step)
    }

    fun installToolbar(actions: JPanel, search: javax.swing.JComponent) {
        add(JPanel(BorderLayout()).apply {
            add(search, BorderLayout.NORTH)
            add(reading.controls, BorderLayout.CENTER)
            add(actions, BorderLayout.EAST)
        }, BorderLayout.SOUTH)
    }

    init {
        add(scroll, BorderLayout.CENTER)
        if (pick == null) add(reading.controls, BorderLayout.SOUTH)
        scroll.border = com.intellij.util.ui.JBUI.Borders.empty()
        scroll.viewportBorder = null
        tree.border = null
        tree.addMouseListener(hoverListener)
        tree.addMouseMotionListener(hoverListener)
        javax.swing.ToolTipManager.sharedInstance().registerComponent(tree)
        val renderer = TutorialCatalogRowRenderer(::catalogContentWidth) { value, expanded ->
            val node = value as? DefaultMutableTreeNode
            val row = node?.userObject as? Row
            val icon = when {
                row == null -> null
                row.point != null -> com.intellij.icons.AllIcons.Nodes.Method
                row.record != null -> com.intellij.icons.AllIcons.FileTypes.Text
                else -> com.intellij.icons.AllIcons.Nodes.Folder
            }
            CatalogRowPresentation(row?.toString().orEmpty(), icon, node?.isLinked() == true,
                if (expanded) 0 else descendantReferences[node]?.size ?: 0,
                row?.isUnread() == true, if (expanded) 0 else hiddenUnread[node] ?: 0)
        }
        tree.cellRenderer = renderer
        val resize = object : java.awt.event.ComponentAdapter() {
            private var lastWidth = 0

            private fun update() {
                val width = catalogContentWidth()
                if (width == lastWidth) return
                lastWidth = width
                tree.cellRenderer = null
                tree.cellRenderer = renderer
            }

            override fun componentResized(event: java.awt.event.ComponentEvent) = update()
            override fun componentMoved(event: java.awt.event.ComponentEvent) = update()
            override fun componentShown(event: java.awt.event.ComponentEvent) = update()
            override fun componentHidden(event: java.awt.event.ComponentEvent) = update()
        }
        tree.addComponentListener(resize)
        scroll.verticalScrollBar.addComponentListener(resize)
        tree.addTreeExpansionListener(object : TreeExpansionListener {
            override fun treeExpanded(event: TreeExpansionEvent) = expansion(event.path, true)
            override fun treeCollapsed(event: TreeExpansionEvent) = expansion(event.path, false)
        })
        tree.addTreeSelectionListener {
            if (refreshing || closed) return@addTreeSelectionListener
            val row = selected()
            if (!searching) session.save(session.state.copy(selected = row?.key))
            if (pick == null && (java.awt.EventQueue.getCurrentEvent() as? java.awt.event.KeyEvent)?.component === tree) {
                row?.point?.let { point -> service.attempt { reading.select(requireNotNull(row.record).id, point.id) } }
            }
        }
        scroll.viewport.addChangeListener { if (!refreshing && !restoringViewport && tree.isShowing) saveViewport() }
        tree.addHierarchyListener { event ->
            if (event.changeFlags and java.awt.event.HierarchyEvent.SHOWING_CHANGED.toLong() != 0L && tree.isShowing) restoreViewport()
        }
        tree.addMouseListener(object : MouseAdapter() {
            override fun mousePressed(event: MouseEvent) {
                if (event.button == MouseEvent.BUTTON3) tree.selectionPath = tree.getPathForLocation(event.x, event.y)
            }
            override fun mouseClicked(event: MouseEvent) {
                if (pick == null && event.button == MouseEvent.BUTTON1 && event.clickCount == 1) {
                    val row = tree.getPathForLocation(event.x, event.y)?.lastPathComponent?.let { (it as? DefaultMutableTreeNode)?.userObject as? Row }
                    row?.record?.let { record ->
                        if (row.point != null) service.attempt { reading.select(record.id, row.point.id) }
                        else service.navigation.markViewed(record.id)
                    }
                }
                if (event.button == MouseEvent.BUTTON1 && event.clickCount == 2) {
                    val path = tree.getPathForLocation(event.x, event.y) ?: return
                    val row = (path.lastPathComponent as? DefaultMutableTreeNode)?.userObject as? Row ?: return
                    if (pick != null) pick.invoke(row.referenceTarget())
                    else if (row.point != null) open(row)
                    else toggle(path)
                }
            }
        })
        tree.inputMap.put(KeyStroke.getKeyStroke("ENTER"), "open")
        tree.actionMap.put("open", object : AbstractAction() {
            override fun actionPerformed(event: java.awt.event.ActionEvent) = openSelection()
        })
        installNativeMenu(tree, ::contextMenu)
        if (pick == null) installCatalogClipboardKeys(tree, service,
            selected = { selected()?.takeIf { it.point == null }?.item },
            pasteTarget = { selected()?.let { row -> if (row.record == null) row.item.id else row.item.parentId } })
    }

    private fun catalogContentWidth(): Int =
        (scroll.viewport.width.takeIf { it > 0 } ?: tree.width) - scrollbarGutterWidth(scroll)

    internal fun contextMenu(): List<NativeMenuItem> {
        val row = selected()
        val target = row?.referenceTarget()
        if (pick != null) return if (target in linkedTargets && removeReference != null && target != null)
            listOf(NativeMenuItem("移除引用") { removeReference.invoke(target) }) else emptyList()
        val reference = row?.let {
            NativeMenuItem("图节点引用…") { showMaterialReferences(service.project, tree, tree.selectionPath?.let(tree::getPathBounds)?.location, it.referenceTarget()) }
        }
        if (row?.point != null) return listOfNotNull(reference)
        val record = row?.record
        if (record != null) return tutorialFileMenu(service, row.item, record, reference) { open(row) }
        val folder = row?.item
        val parentId = folder?.id
        val writable = !service.store.readOnly
        val clipboard = service.catalogClipboard
        return buildList {
            add(NativeMenuItem("新建文件夹", writable) {
                input("新建文件夹", "")?.let { title -> change { catalog.createFolder(parentId, title) } }
            })
            if (folder != null) {
                add(NativeMenuItem("剪切", writable) { clipboard.put(folder, cut = true) })
                add(NativeMenuItem("复制") { clipboard.put(folder, cut = false) })
            }
            add(NativeMenuItem("粘贴", clipboard.canPaste(parentId)) { service.attempt { clipboard.paste(parentId) } })
            if (folder != null) add(NativeMenuItem("重命名", writable) {
                input("重命名", folder.title)?.let { title -> change { catalog.rename(folder.id, title) } }
            })
            if (reference != null) add(reference)
        }
    }

    fun setLinkedTargets(targets: Set<TutorialReferenceTarget>, expandMatches: Boolean = false) {
        if (linkedTargets == targets) return
        linkedTargets = targets
        updateReferenceMarks()
        if (expandMatches) {
            root.preorderEnumeration().asSequence().filterIsInstance<DefaultMutableTreeNode>().forEach { node ->
                if ((node.userObject as? Row)?.referenceTarget() in targets) tree.makeVisible(TreePath(node.path))
            }
        }
        tree.repaint()
    }

    fun linkedSteps(tutorialId: String): Collection<String> = fileReferences[tutorialId].orEmpty()

    private fun DefaultMutableTreeNode.isLinked(): Boolean = (userObject as? Row)?.referenceTarget() in linkedTargets

    /** 按目录路径统计，去重同一文件的多份目录入口。 */
    private fun updateReferenceMarks() {
        descendantReferences.clear()
        fileReferences.clear()
        if (linkedTargets.isEmpty()) return
        for (node in root.preorderEnumeration().asSequence().filterIsInstance<DefaultMutableTreeNode>()) {
            val target = (node.userObject as? Row)?.referenceTarget() ?: continue
            if (target !in linkedTargets) continue
            var name = node.toString()
            var parent = node.parent as? DefaultMutableTreeNode
            while (parent != null && parent !== root) {
                descendantReferences.getOrPut(parent) { linkedMapOf() }.putIfAbsent(target, name)
                name = "$parent / $name"
                parent = parent.parent as? DefaultMutableTreeNode
            }
        }
        for ((node, targets) in descendantReferences) {
            val target = (node.userObject as Row).referenceTarget()
            if (target.kind == TutorialReferenceKind.FILE) fileReferences[target.id] = targets.values
        }
    }

    fun moveSelection(delta: Int) {
        if (tree.rowCount == 0) return
        val row = ((tree.selectionRows?.firstOrNull() ?: -1) + delta).coerceIn(0, tree.rowCount - 1)
        tree.setSelectionRow(row)
        tree.scrollRowToVisible(row)
    }

    fun openSelection() {
        val row = selected() ?: return
        if (pick != null) pick.invoke(row.referenceTarget())
        else if (row.point != null) open(row)
        else tree.selectionPath?.let(::toggle)
    }

    private fun toggle(path: TreePath) {
        if (tree.isExpanded(path)) tree.collapsePath(path) else tree.expandPath(path)
    }

    fun revealReference(target: TutorialReferenceTarget) {
        val path = firstReferencePath(setOf(target)) ?: return
        tree.makeVisible(path)
        tree.selectionPath = path
        tree.scrollPathToVisible(path)
        saveViewport()
    }

    fun selectReference(target: TutorialReferenceTarget) {
        val path = firstReferencePath(setOf(target)) ?: return
        reading.close()
        val wasRefreshing = refreshing
        refreshing = true
        try {
            revealReference(target)
            if (target.kind != TutorialReferenceKind.STEP) tree.expandPath(path)
        } finally {
            refreshing = wasRefreshing
        }
        if (!searching) {
            val selected = (path.lastPathComponent as DefaultMutableTreeNode).userObject as Row
            val state = session.state
            session.save(state.copy(selected = selected.key, expanded = state.expanded +
                path.path.filterIsInstance<DefaultMutableTreeNode>().filter { tree.isExpanded(TreePath(it.path)) }
                    .mapNotNull { (it.userObject as? Row)?.key }))
            saveViewport()
        }
    }

    /** 展开通往首条引用的路径，保留当前选中的讲解步骤。 */
    fun scrollToFirstReference(targets: Set<TutorialReferenceTarget>) {
        val path = firstReferencePath(targets) ?: return
        restoreGeneration++
        restoringViewport = false
        tree.scrollPathToVisible(path)
        saveViewport()
    }

    private fun firstReferencePath(targets: Set<TutorialReferenceTarget>, entryId: String? = null): TreePath? =
        root.preorderEnumeration().asSequence().filterIsInstance<DefaultMutableTreeNode>()
            .firstOrNull { node ->
                (node.userObject as? Row)?.let { it.referenceTarget() in targets && (entryId == null || it.item.id == entryId) } == true
            }?.let { TreePath(it.path) }

    fun selectedReferences(): Set<TutorialReferenceTarget>? =
        (tree.selectionPath?.lastPathComponent as? DefaultMutableTreeNode)?.preorderEnumeration()?.asSequence()
            ?.filterIsInstance<DefaultMutableTreeNode>()
            ?.mapNotNull { (it.userObject as? Row)?.referenceTarget() }?.toSet()

    private fun input(title: String, initial: String): String? =
        Messages.showInputDialog(this, "目录名称", title, null, initial, null)?.trim()?.takeIf { it.isNotEmpty() }

    private fun selected() = (tree.selectionPath?.lastPathComponent as? DefaultMutableTreeNode)?.userObject as? Row

    fun ancestorFolders(tutorialId: String): List<String> =
        catalog.folderAncestors(tutorialId, selected()?.item?.id)

    fun continueIn(item: CatalogItem, delta: Int) {
        val target = TutorialReferenceTarget(TutorialReferenceKind.FILE, requireNotNull(item.tutorialId))
        firstReferencePath(setOf(target), item.id)?.let { tree.selectionPath = it }
        reading.continueIn(item, delta)
    }

    private fun open(row: Row) {
        val record = row.record ?: return
        service.attempt {
            saveViewport()
            reading.detail(record.id, row.point?.id)
            opened()
        }
    }

    private fun change(action: () -> Unit) = service.attempt { action(); service.changed("catalog") }

    fun refresh(records: List<TutorialRecord>, query: String = "") {
        if (closed) return
        if (tree.isShowing) saveViewport()
        hover(null)
        refreshing = true
        val state = session.state
        val previousSelection = selected()?.key
        searching = query.isNotBlank()
        val byId = records.associateBy { it.id }
        val items = catalog.snapshot()
        root.removeAllChildren()
        val reveal = mutableListOf<DefaultMutableTreeNode>()
        val children = items.groupBy { it.parentId }
        fun append(parent: DefaultMutableTreeNode, parentId: String?, filter: String) {
            for (item in children[parentId].orEmpty()) {
                if (item.tutorialId != null) {
                    byId[item.tutorialId]?.let { appendFile(parent, item, it, filter, reveal) }
                    continue
                }
                val matches = filter.isNotBlank() && item.title.contains(filter, ignoreCase = true)
                val node = DefaultMutableTreeNode(Row(item, null))
                append(node, item.id, if (matches) "" else filter)
                if (filter.isBlank() || matches || node.childCount > 0) parent.add(node)
                if (matches) reveal += node
            }
        }
        append(root, null, query)
        catalog.unfiled(records).forEach {
            appendFile(root, it, byId.getValue(requireNotNull(it.tutorialId)), query, reveal)
        }
        updateReferenceMarks()
        updateUnreadCounts()
        (tree.model as DefaultTreeModel).reload()
        val nodes = root.preorderEnumeration().toList().filterIsInstance<DefaultMutableTreeNode>()
        if (searching) {
            reveal.forEach { tree.makeVisible(TreePath(it.path)) }
            tree.selectionPath = nodes.firstOrNull { (it.userObject as? Row)?.key == previousSelection }
                ?.let { TreePath(it.path) }?.takeIf(tree::isVisible)
            refreshing = false
            return
        }
        val valid = nodes.mapNotNull { (it.userObject as? Row)?.key }.toSet()
        tree.expandsSelectedPaths = false
        for (node in nodes) {
            val row = node.userObject as? Row ?: continue
            val path = TreePath(node.path)
            if (row.key in state.expanded) tree.expandPath(path)
            if (row.key == state.selected) tree.selectionPath = path
        }
        // 展开隐藏的子目录会连带展开父目录，最后再应用父目录的收起状态。
        for (node in nodes.asReversed()) {
            val row = node.userObject as? Row ?: continue
            if (row.key !in state.expanded) tree.collapsePath(TreePath(node.path))
        }
        tree.expandsSelectedPaths = true
        session.save(state.copy(expanded = state.expanded.intersect(valid), selected = state.selected?.takeIf { it in valid }, top = state.top?.takeIf { it in valid }))
        refreshing = false
        restoreViewport()
    }

    /** 使用树的整行背景，悬停不改变实际选择。 */
    private fun hover(path: TreePath?) {
        val previous = hoveredPath
        if (previous == path) return
        hoveredPath = path
        TreeUtil.repaintPath(tree, previous)
        TreeUtil.repaintPath(tree, path)
    }

    private fun appendFile(parent: DefaultMutableTreeNode, item: CatalogItem, record: TutorialRecord, query: String,
                           reveal: MutableList<DefaultMutableTreeNode>) {
        val annotations = service.store.annotations(record.id)
        val entries = tutorialOutline(record.markdown, annotations)
        val matches = matchingTutorialOutline(record, entries, annotations, query)
        if (matches?.isEmpty() == true && !record.markdown.substring(0, tutorialSteps(record.markdown).firstOrNull()?.markerStart
                ?: record.markdown.length).contains(query, ignoreCase = true)) return
        val file = DefaultMutableTreeNode(Row(item, record))
        parent.add(file)
        val included = entries.filter { matches == null || it.id in matches }
        val nodes = included.associate { it.id to DefaultMutableTreeNode(Row(item, record, it)) }
        included.forEach { entry -> (nodes[entry.parent] ?: file).add(nodes.getValue(entry.id)) }
        if (query.isNotBlank()) reveal.addAll(if (matches == null) listOf(file) else listOf(file) + nodes.values)
    }

    private fun expansion(path: TreePath, expanded: Boolean) {
        if (refreshing || closed || searching) return
        val id = ((path.lastPathComponent as? DefaultMutableTreeNode)?.userObject as? Row)?.key ?: return
        session.save(session.state.copy(expanded = if (expanded) session.state.expanded + id else session.state.expanded - id))
    }

    fun saveViewport() {
        if (closed || refreshing || restoringViewport || searching || tree.rowCount == 0 || scroll.viewport.extentSize.height <= 0) return
        val y = scroll.viewport.viewPosition.y
        val path = tree.getClosestPathForLocation(0, y) ?: return
        val id = ((path.lastPathComponent as? DefaultMutableTreeNode)?.userObject as? Row)?.key ?: return
        val bounds = tree.getPathBounds(path) ?: return
        session.save(session.state.copy(top = id, offset = y - bounds.y))
    }

    fun restoreViewport() {
        if (closed || searching) return
        restoringViewport = true
        val generation = ++restoreGeneration
        SwingUtilities.invokeLater {
            if (closed || searching || generation != restoreGeneration) return@invokeLater
            val state = session.state
            val node = root.preorderEnumeration().toList().filterIsInstance<DefaultMutableTreeNode>().firstOrNull { (it.userObject as? Row)?.key == state.top }
            val bounds = node?.let { tree.getPathBounds(TreePath(it.path)) }
            val target = bounds?.let { it.y + state.offset } ?: 0
            val maximum = (tree.preferredSize.height - scroll.viewport.extentSize.height).coerceAtLeast(0)
            scroll.viewport.viewPosition = java.awt.Point(0, target.coerceIn(0, maximum))
            restoringViewport = false
        }
    }

    override fun close() {
        saveViewport()
        reading.close()
        tree.removeMouseListener(hoverListener)
        tree.removeMouseMotionListener(hoverListener)
        hover(null)
        closed = true
        restoreGeneration++
        javax.swing.ToolTipManager.sharedInstance().unregisterComponent(tree)
    }
}
