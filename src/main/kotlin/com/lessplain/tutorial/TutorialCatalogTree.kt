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
    }.apply { isRootVisible = false; showsRootHandles = true }
    private val hoverListener = object : MouseAdapter() {
        override fun mouseEntered(event: MouseEvent) = mouseMoved(event)
        override fun mouseMoved(event: MouseEvent) = hover(TreeUtil.getPathForLocation(tree, event.x, event.y))
        override fun mouseExited(event: MouseEvent) = hover(null)
    }
    internal val scroll = JBScrollPane(tree).apply { horizontalScrollBarPolicy = javax.swing.ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER }
    private var linkedTargets: Set<TutorialReferenceTarget> = emptySet()
    private var unread = emptyList<com.lessplain.ide.PendingResult>()

    fun setUnread(results: List<com.lessplain.ide.PendingResult>) {
        if (unread != results) { unread = results; tree.repaint() }
    }
    private val descendantReferences = mutableMapOf<DefaultMutableTreeNode, MutableMap<TutorialReferenceTarget, String>>()
    private val fileReferences = mutableMapOf<String, Collection<String>>()
    private val catalog get() = service.catalog
    private var refreshing = false
    private var restoringViewport = false
    private var closed = false
    private var restoreGeneration = 0
    var onStepSelected: (String, String) -> Unit = { _, _ -> }
    private val reading = TutorialCatalogReading(service) { id, step ->
        val node = root.preorderEnumeration().toList().filterIsInstance<DefaultMutableTreeNode>().firstOrNull {
            val row = it.userObject as? Row
            row?.record?.id == id && row.point?.id == step
        }
        if (node != null) {
            refreshing = true
            try { tree.selectionPath = TreePath(node.path); tree.scrollPathToVisible(TreePath(node.path)) }
            finally { refreshing = false }
            session.save(session.state.copy(selected = (node.userObject as Row).key))
        }
        onStepSelected(id, step)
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
                unread.any { result -> row?.record?.id == result.tutorialId &&
                    (row?.point == null || row.point.id == "answer:${result.annotationId}" || row.point.id == result.stepId) })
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
            session.save(session.state.copy(selected = row?.key))
            if (pick == null && java.awt.EventQueue.getCurrentEvent() is java.awt.event.KeyEvent) {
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
                    if (row?.point != null) service.attempt { reading.select(row.record!!.id, row.point.id) }
                }
                if (event.button == MouseEvent.BUTTON1 && event.clickCount == 2) {
                    val path = tree.getPathForLocation(event.x, event.y) ?: return
                    val row = (path.lastPathComponent as? DefaultMutableTreeNode)?.userObject as? Row ?: return
                    if (pick != null) pick.invoke(row.referenceTarget())
                    else if (row.record != null) open(row)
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

    private fun contextMenu(): List<NativeMenuItem> {
        val row = selected()
        val target = row?.referenceTarget()
        if (pick != null) return if (target in linkedTargets && removeReference != null && target != null)
            listOf(NativeMenuItem("移除引用") { removeReference.invoke(target) }) else emptyList()
        val reference = row?.let {
            NativeMenuItem("图节点引用…") { showMaterialReferences(service.project, tree, tree.selectionPath?.let(tree::getPathBounds)?.location, it.referenceTarget()) }
        }
        if (row?.point != null) return listOfNotNull(reference)
        val record = row?.record
        if (record != null) return tutorialFileMenu(service, row.item, record, reference)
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
        else if (row.record != null) open(row)
        else tree.selectionPath?.let { if (tree.isExpanded(it)) tree.collapsePath(it) else tree.expandPath(it) }
    }

    fun revealReference(target: TutorialReferenceTarget) {
        val path = firstReferencePath(setOf(target)) ?: return
        tree.makeVisible(path)
        tree.selectionPath = path
        tree.scrollPathToVisible(path)
        saveViewport()
    }

    fun selectReference(target: TutorialReferenceTarget) {
        revealReference(target)
        if (target.kind == TutorialReferenceKind.STEP) service.attempt { reading.select(target.id, target.stepId) }
        else reading.close()
    }

    /** 展开通往首条引用的路径，保留当前选中的讲解步骤。 */
    fun scrollToFirstReference(targets: Set<TutorialReferenceTarget>) {
        val path = firstReferencePath(targets) ?: return
        restoreGeneration++
        restoringViewport = false
        tree.scrollPathToVisible(path)
        saveViewport()
    }

    private fun firstReferencePath(targets: Set<TutorialReferenceTarget>): TreePath? =
        root.preorderEnumeration().asSequence().filterIsInstance<DefaultMutableTreeNode>()
            .firstOrNull { (it.userObject as? Row)?.referenceTarget() in targets }?.let { TreePath(it.path) }

    fun selectedReferences(): Set<TutorialReferenceTarget>? =
        (tree.selectionPath?.lastPathComponent as? DefaultMutableTreeNode)?.preorderEnumeration()?.asSequence()
            ?.filterIsInstance<DefaultMutableTreeNode>()
            ?.mapNotNull { (it.userObject as? Row)?.referenceTarget() }?.toSet()

    private fun input(title: String, initial: String): String? =
        Messages.showInputDialog(this, "目录名称", title, null, initial, null)?.trim()?.takeIf { it.isNotEmpty() }

    private fun selected() = (tree.selectionPath?.lastPathComponent as? DefaultMutableTreeNode)?.userObject as? Row

    private fun open(row: Row) {
        val record = row.record ?: return
        service.attempt {
            saveViewport()
            val result = unread.filter { it.tutorialId == record.id }.maxByOrNull { it.createdAt }
            if (row.point == null && result != null) {
                reading.close()
                service.navigation.openResult(result)
            } else reading.detail(record.id, row.point?.id)
            opened()
        }
    }

    private fun change(action: () -> Unit) = service.attempt { action(); service.changed("catalog") }

    fun refresh(records: List<TutorialRecord>) {
        if (closed) return
        if (tree.isShowing) saveViewport()
        hover(null)
        refreshing = true
        val state = session.state.copy(selected = selected()?.key ?: session.state.selected)
        val byId = records.associateBy { it.id }
        val items = catalog.snapshot()
        val referenced = items.mapNotNull { it.tutorialId }.toSet()
        root.removeAllChildren()
        fun append(parent: DefaultMutableTreeNode, parentId: String?) {
            for (item in items.filter { it.parentId == parentId }) {
                if (item.tutorialId != null && item.tutorialId !in byId) continue
                val node = DefaultMutableTreeNode(Row(item, item.tutorialId?.let(byId::get)))
                parent.add(node)
                if (item.tutorialId == null) append(node, item.id) else appendOutline(node)
            }
        }
        append(root, null)
        records.filterNot { it.id in referenced }.sortedByDescending { it.createdAt }.forEach {
            root.add(DefaultMutableTreeNode(Row(CatalogItem("unfiled:${it.id}", null, it.title, it.id), it)).also(::appendOutline))
        }
        updateReferenceMarks()
        (tree.model as DefaultTreeModel).reload()
        val nodes = root.preorderEnumeration().toList().filterIsInstance<DefaultMutableTreeNode>()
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

    private fun appendOutline(file: DefaultMutableTreeNode) {
        val row = file.userObject as Row
        val record = row.record ?: return
        val entries = tutorialOutline(record.markdown, service.store.annotations(record.id))
        val nodes = entries.associate { it.id to DefaultMutableTreeNode(Row(row.item, record, it)) }
        entries.forEach { entry -> (nodes[entry.parent] ?: file).add(nodes.getValue(entry.id)) }
    }

    private fun expansion(path: TreePath, expanded: Boolean) {
        if (refreshing || closed) return
        val id = ((path.lastPathComponent as? DefaultMutableTreeNode)?.userObject as? Row)?.key ?: return
        session.save(session.state.copy(expanded = if (expanded) session.state.expanded + id else session.state.expanded - id))
    }

    fun saveViewport() {
        if (closed || refreshing || restoringViewport || tree.rowCount == 0 || scroll.viewport.extentSize.height <= 0) return
        val y = scroll.viewport.viewPosition.y
        val path = tree.getClosestPathForLocation(0, y) ?: return
        val id = ((path.lastPathComponent as? DefaultMutableTreeNode)?.userObject as? Row)?.key ?: return
        val bounds = tree.getPathBounds(path) ?: return
        session.save(session.state.copy(top = id, offset = y - bounds.y))
    }

    fun restoreViewport() {
        if (closed) return
        restoringViewport = true
        val generation = ++restoreGeneration
        SwingUtilities.invokeLater {
            if (closed || generation != restoreGeneration) return@invokeLater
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
