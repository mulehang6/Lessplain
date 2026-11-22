package com.lessplain.tutorial

import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.Messages
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.render.RenderingUtil
import com.intellij.ui.tree.TreePathBackgroundSupplier
import com.intellij.ui.treeStructure.Tree
import com.intellij.util.ui.tree.TreeUtil
import com.lessplain.ui.NativeMenuItem
import com.lessplain.ui.installNativeMenu
import java.awt.BorderLayout
import java.awt.Color
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.AbstractAction
import javax.swing.JComponent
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
internal class TutorialCatalogTree(private val service: TutorialService, private val opened: () -> Unit) : JPanel(BorderLayout()), AutoCloseable {
    private data class Row(val item: CatalogItem, val record: TutorialRecord?, val point: TutorialOutlineEntry? = null) {
        val key get() = point?.let { "${item.id}/step/${it.id}" } ?: item.id
        override fun toString(): String = point?.label ?: record?.title ?: item.title
    }
    private val root = DefaultMutableTreeNode("教程")
    private var hoveredPath: TreePath? = null
    val tree: Tree = object : Tree(DefaultTreeModel(root)), TreePathBackgroundSupplier {
        override fun getToolTipText(event: MouseEvent): String? = getPathForLocation(event.x, event.y)?.path?.drop(1)?.joinToString(" / ")

        override fun getPathBackground(path: TreePath, row: Int): Color? =
            if (path == hoveredPath) RenderingUtil.getHoverBackground(this) else null
    }.apply { isRootVisible = false; showsRootHandles = true }
    private val hoverListener = object : MouseAdapter() {
        override fun mouseEntered(event: MouseEvent) = mouseMoved(event)
        override fun mouseMoved(event: MouseEvent) = hover(TreeUtil.getPathForLocation(tree, event.x, event.y))
        override fun mouseExited(event: MouseEvent) = hover(null)
    }
    internal val scroll = JBScrollPane(tree)
    private val catalog get() = service.catalog
    private val session get() = service.catalogSession
    private var refreshing = false
    private var restoringViewport = false
    private var closed = false
    private var restoreGeneration = 0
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
    }

    init {
        add(scroll, BorderLayout.CENTER)
        add(reading.controls, BorderLayout.SOUTH)
        scroll.border = com.intellij.util.ui.JBUI.Borders.empty()
        scroll.viewportBorder = null
        tree.border = null
        tree.addMouseListener(hoverListener)
        tree.addMouseMotionListener(hoverListener)
        javax.swing.ToolTipManager.sharedInstance().registerComponent(tree)
        tree.cellRenderer = object : com.intellij.ui.ColoredTreeCellRenderer() {
            override fun customizeCellRenderer(owner: JTree, value: Any?, selected: Boolean, expanded: Boolean, leaf: Boolean, row: Int, focus: Boolean) {
                val entry = (value as? DefaultMutableTreeNode)?.userObject as? Row ?: return
                append(entry.toString())
                icon = when {
                    entry.point != null -> com.intellij.icons.AllIcons.Nodes.Method
                    entry.record != null -> com.intellij.icons.AllIcons.FileTypes.Text
                    else -> com.intellij.icons.AllIcons.Nodes.Folder
                }
                isOpaque = false
                border = null
            }
        }
        tree.addTreeExpansionListener(object : TreeExpansionListener {
            override fun treeExpanded(event: TreeExpansionEvent) = expansion(event.path, true)
            override fun treeCollapsed(event: TreeExpansionEvent) = expansion(event.path, false)
        })
        tree.addTreeSelectionListener {
            if (!refreshing && !closed) session.save(session.state.copy(selected = selected()?.key))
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
                if (event.button == MouseEvent.BUTTON1 && event.clickCount == 1) {
                    val row = tree.getPathForLocation(event.x, event.y)?.lastPathComponent?.let { (it as? DefaultMutableTreeNode)?.userObject as? Row }
                    if (row?.point != null) service.attempt { reading.select(row.record!!.id, row.point.id) }
                }
                if (event.button == MouseEvent.BUTTON1 && event.clickCount == 2) {
                    val path = tree.getPathForLocation(event.x, event.y) ?: return
                    val row = (path.lastPathComponent as? DefaultMutableTreeNode)?.userObject as? Row ?: return
                    if (row.record != null) open(row)
                }
            }
        })
        tree.inputMap.put(KeyStroke.getKeyStroke("ENTER"), "open")
        tree.actionMap.put("open", object : AbstractAction() {
            override fun actionPerformed(event: java.awt.event.ActionEvent) = openSelection()
        })
        installNativeMenu(tree) {
            val row = selected()
            val folder = row?.item?.takeIf { row.point == null && it.tutorialId == null }
            val writable = !service.store.readOnly
            if (row?.point != null) return@installNativeMenu listOf(
                NativeMenuItem("开始讲解") { service.attempt { reading.select(row.record!!.id, row.point.id) } },
                NativeMenuItem("查看正文") { open(row) },
            )
            buildList {
                if (row?.record == null) addAll(listOf(
                NativeMenuItem("新建目录", writable) { createFolder(folder?.id) },
                NativeMenuItem("重命名目录", writable && folder != null) {
                    folder?.let { item -> input("重命名目录", item.title)?.let { title -> change { catalog.rename(item.id, title) } } }
                },
                NativeMenuItem("解散目录，保留内容", writable && folder != null) { folder?.let { change { catalog.dissolve(it.id) } } },
                )) else addAll(listOf(
                NativeMenuItem("开始讲解") { service.attempt { tutorialSteps(row.record.markdown).firstOrNull()?.let { reading.select(row.record.id, it.id) } } },
                NativeMenuItem("在编辑器打开") { service.attempt { service.open(row.record.id) } },
                NativeMenuItem("移除此处引用", writable && !row.item.id.startsWith("unfiled:")) { change { catalog.removeReference(row.item.id) } },
                NativeMenuItem("删除教程", writable) { service.deleteTutorial(row.record.id) },
                ))
                if (row != null) add(NativeMenuItem("移动到目录", writable) { relocate(row) })
            }
        }
    }

    fun createFolder(parent: String? = null) { input("新建目录", "")?.let { title -> change { catalog.createFolder(parent, title) } } }

    fun moveSelection(delta: Int) {
        if (tree.rowCount == 0) return
        val row = ((tree.selectionRows?.firstOrNull() ?: -1) + delta).coerceIn(0, tree.rowCount - 1)
        tree.setSelectionRow(row)
        tree.scrollRowToVisible(row)
    }

    fun openSelection() {
        val row = selected() ?: return
        if (row.record != null) open(row)
        else tree.selectionPath?.let { if (tree.isExpanded(it)) tree.collapsePath(it) else tree.expandPath(it) }
    }

    private fun input(title: String, initial: String): String? =
        Messages.showInputDialog(this, "目录名称", title, null, initial, null)?.trim()?.takeIf { it.isNotEmpty() }

    private fun selected() = (tree.selectionPath?.lastPathComponent as? DefaultMutableTreeNode)?.userObject as? Row

    private fun open(row: Row) { row.record?.let { service.attempt { saveViewport(); reading.detail(it.id, row.point?.id); opened() } } }

    private fun change(action: () -> Unit) = service.attempt { action(); service.changed("catalog") }

    private fun relocate(row: Row) {
        val choices = mutableListOf(FolderChoice(null, "目录根层"))
        val folders = catalog.snapshot().filter { it.tutorialId == null }
        val byId = folders.associateBy { it.id }
        for (folder in folders) {
            val ancestors = generateSequence(folder) { it.parentId?.let(byId::get) }.toList()
            if (ancestors.any { it.id == row.item.id }) continue
            choices += FolderChoice(folder.id, ancestors.asReversed().joinToString(" / ") { it.title })
        }
        val dialog = FolderDestinationDialog(service.project, choices)
        if (!dialog.showAndGet()) return
        change {
            val parent = dialog.destination()
            if (row.item.id.startsWith("unfiled:")) catalog.place(row.record!!.id, row.record.title, parent)
            else catalog.move(row.item.id, parent)
        }
    }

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

private data class FolderChoice(val id: String?, val title: String) { override fun toString() = title }

private class FolderDestinationDialog(project: com.intellij.openapi.project.Project, choices: List<FolderChoice>) : DialogWrapper(project) {
    private val folders = ComboBox(choices.toTypedArray())
    init { title = "选择目标目录"; init() }
    override fun createCenterPanel(): JComponent = folders
    fun destination(): String? = (folders.selectedItem as FolderChoice).id
}
