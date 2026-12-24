package com.lessplain.ui.history

import com.intellij.icons.AllIcons
import com.intellij.openapi.ui.Messages
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import com.lessplain.ide.UnderstandingService
import com.lessplain.ide.results.PendingResult
import com.lessplain.storage.RecordHeader
import com.lessplain.ui.components.CanvasUiFonts
import com.lessplain.ui.components.UnreadDotIcon
import com.lessplain.ui.components.list.ListSelectionPanel
import com.lessplain.ui.components.list.installListMenu
import com.lessplain.ui.components.popup.NativeMenuItem
import java.awt.BorderLayout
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

internal data class RecordListItem(
    val key: String,
    val title: String,
    val recordId: String?,
    val pending: PendingResult? = null,
    val pendingCount: Int = 0,
    val hasUnread: Boolean = pending != null,
    val folder: String? = null,
    val childCount: Int = 0,
    val label: String = title,
    val basisLabel: String? = null,
)

/** 历史和最近共用准确命中的原生列表；右键菜单是唯一删除入口。 */
internal class RecordListPanel(private val service: UnderstandingService, allowDeletion: Boolean = true, private val choose: (RecordListItem) -> Unit) : JPanel(BorderLayout()), AutoCloseable {
    private val model = DefaultListModel<RecordListItem>()
    private val collapsed = mutableSetOf<String>()
    private var folders = HistoryFolderPage()
    private var rows = emptyList<RecordListItem>()
    private var hovered = -1
    private var pointerActive = false
    val list = object : JBList<RecordListItem>(model) {
        override fun getScrollableTracksViewportWidth() = true
        override fun locationToIndex(location: Point?): Int {
            if (location == null) return -1
            val index = super.locationToIndex(location)
            return index.takeIf { it >= 0 && getCellBounds(it, it)?.contains(location) == true } ?: -1
        }
        override fun getToolTipText(event: MouseEvent): String? = locationToIndex(event.point).takeIf { it >= 0 }?.let {
            val row = model.getElementAt(it)
            listOfNotNull(row.title, row.basisLabel).joinToString(" · ")
        }
    }
    private val fonts = CanvasUiFonts(listOf(list)) { list.fixedCellHeight = UIUtil.getLabelFont().size + JBUI.scale(22); list.revalidate(); list.repaint() }
    init {
        list.emptyText.text = "暂无记录"
        list.setExpandableItemsEnabled(false)
        list.fixedCellHeight = UIUtil.getLabelFont().size + JBUI.scale(22)
        list.cellRenderer = ListCellRenderer { owner, value, index, _, _ ->
            val active = index == if (pointerActive) hovered else list.selectedIndex
            ListSelectionPanel(owner.background, owner.selectionBackground.takeIf { active }, JBUI.insets(2, 2)).apply {
                layout = BorderLayout()
                border = JBUI.Borders.empty(6, if (value.folder != null && value.recordId != null) 42 else 12, 6, 12)
                add(JPanel(java.awt.FlowLayout(java.awt.FlowLayout.TRAILING, JBUI.scale(6), 0)).apply {
                    isOpaque = false
                    if (value.hasUnread) add(JLabel(UnreadDotIcon).apply { toolTipText = "有未读" })
                    if (value.pendingCount > 0) add(JLabel("待答 ${value.pendingCount}"))
                    if (value.childCount > 0) add(JLabel("${value.childCount} 张"))
                }, BorderLayout.EAST)
                if (value.childCount > 0) {
                    add(JLabel(javax.swing.UIManager.getIcon(if (value.folder in collapsed) "Tree.collapsedIcon" else "Tree.expandedIcon"))
                        .apply { border = JBUI.Borders.emptyRight(4) }, BorderLayout.WEST)
                }
                add(JLabel().apply {
                    putClientProperty("html.disable", true)
                    text = value.label
                    font = UIUtil.getLabelFont()
                    if (value.childCount > 0) {
                        icon = AllIcons.Nodes.Folder
                        font = font.deriveFont(java.awt.Font.BOLD)
                    }
                    foreground = if (active) owner.selectionForeground else owner.foreground
                })
            }
        }
        list.addMouseListener(object : MouseAdapter() {
            override fun mouseExited(event: MouseEvent) { hovered = -1; pointerActive = true; list.repaint() }
            override fun mouseClicked(event: MouseEvent) {
                if (event.button == MouseEvent.BUTTON1 && event.clickCount == 1) list.locationToIndex(event.point).takeIf { it >= 0 }?.let { list.selectedIndex = it; open(model[it]) }
            }
        })
        list.addMouseMotionListener(object : java.awt.event.MouseMotionAdapter() {
            override fun mouseMoved(event: MouseEvent) {
                pointerActive = true
                val next = list.locationToIndex(event.point)
                if (hovered != next) ToolTipManager.sharedInstance().mouseExited(MouseEvent(list, MouseEvent.MOUSE_EXITED, event.`when`, 0, -1, -1, 0, false))
                hovered = next; list.repaint()
            }
        })
        list.addKeyListener(object : java.awt.event.KeyAdapter() {
            override fun keyPressed(event: java.awt.event.KeyEvent) { pointerActive = false; list.repaint() }
        })
        list.addListSelectionListener { list.repaint() }
        list.inputMap.put(KeyStroke.getKeyStroke("ENTER"), "open")
        list.actionMap.put("open", object : AbstractAction() {
            override fun actionPerformed(event: java.awt.event.ActionEvent) { list.selectedValue?.let(::open) }
        })
        for (key in listOf("LEFT", "RIGHT")) {
            list.inputMap.put(KeyStroke.getKeyStroke(key), "folder-$key")
            list.actionMap.put("folder-$key", object : AbstractAction() {
                override fun actionPerformed(event: java.awt.event.ActionEvent) {
                    val row = list.selectedValue ?: return
                    val folder = row.folder ?: return
                    if (row.recordId != null) {
                        if (key == "LEFT") list.setSelectedValue(model.elements().asSequence().firstOrNull { it.key == "folder:$folder" }, true)
                    } else if ((folder in collapsed) == (key == "RIGHT")) open(row)
                }
            })
        }
        if (allowDeletion) installListMenu(list, actions = ::menu)
        ToolTipManager.sharedInstance().registerComponent(list)
        add(JBScrollPane(list, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED, ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER).apply { border = JBUI.Borders.empty(); viewportBorder = JBUI.Borders.empty() })
    }
    fun records(
        values: List<RecordHeader>, unread: Map<String, PendingResult> = emptyMap(),
        summaries: Map<String, com.lessplain.storage.search.UnderstandingHistorySummary> = emptyMap(),
        page: HistoryFolderPage = HistoryFolderPage(),
    ) {
        folders = page
        rows = values.map { RecordListItem(it.id, it.title, it.id, unread[it.id], summaries[it.id]?.pending ?: 0, basisLabel = summaries[it.id]?.basisLabel) }
        refresh()
    }

    private fun open(row: RecordListItem) {
        if (row.recordId != null) return choose(row)
        val name = row.folder ?: return
        if (!collapsed.add(name)) collapsed.remove(name)
        refresh()
        list.repaint()
    }

    private fun menu(row: RecordListItem): List<NativeMenuItem> = buildList {
        val id = row.recordId
        val folder = row.folder
        val ids = if (id != null) setOf(id) else folders.members.filterValues { it == folder }.keys
        fun move(name: String?) {
            if (service.project.isDisposed) return
            if (name != null) collapsed.remove(name)
            service.historyFolders.assign(ids, name)
            service.notifyChanged()
        }
        if (id == null) {
            add(NativeMenuItem("重命名文件夹…") {
                Messages.showInputDialog(service.project, "文件夹名称", "重命名文件夹", null, folder, null)
                    ?.trim()?.takeIf { it.isNotEmpty() && it != folder }?.let(::move)
            })
            add(NativeMenuItem("解散文件夹并保留所有图") { move("") })
        } else {
            add(NativeMenuItem("移到新文件夹…") {
                Messages.showInputDialog(service.project, "文件夹名称", "移到新文件夹", null)
                    ?.trim()?.takeIf(String::isNotEmpty)?.let(::move)
            })
            for (name in folders.names) if (name != folder) {
                add(NativeMenuItem("移到「$name」", icon = AllIcons.Nodes.Folder) { move(name) })
            }
            if (folder != null) add(NativeMenuItem("移出文件夹") { move("") })
            if (id in service.historyFolders.entries) add(NativeMenuItem("恢复自动分组") { move(null) })
            add(NativeMenuItem("删除", !service.readOnly) { service.deleteRoot(id, row.title) })
        }
    }

    private fun refresh() {
        val values = folderRows(rows, folders.members, collapsed)
        val selected = list.selectedValue?.key
        val index = list.selectedIndex
        if (model.size == values.size && values.indices.all { model[it] == values[it] }) return
        model.clear()
        model.addAll(values)
        hovered = -1; pointerActive = false
        list.selectedIndex = values.indexOfFirst { it.key == selected }.takeIf { it >= 0 }
            ?: values.indexOfFirst { selected == null && it.recordId != null && it.recordId == service.panelRecordId }.takeIf { it >= 0 }
            ?: index.coerceIn(0, (values.size - 1).coerceAtLeast(0)).takeIf { values.isNotEmpty() } ?: -1
    }
    override fun close() { fonts.close(); ToolTipManager.sharedInstance().unregisterComponent(list) }
}
