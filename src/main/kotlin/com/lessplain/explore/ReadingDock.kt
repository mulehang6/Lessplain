package com.lessplain.explore

import com.google.gson.Gson
import com.intellij.icons.AllIcons
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.util.ui.JBUI
import com.lessplain.diagram.UnderstandingDiagram
import com.lessplain.diagram.interaction.selectUnderstandingNode
import com.lessplain.explore.changes.Change
import com.lessplain.ide.UnderstandingService
import java.awt.*
import java.awt.datatransfer.StringSelection
import java.awt.event.*
import java.nio.file.Files
import javax.swing.*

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
    private enum class Page { CHANGES, EVIDENCE, CONNECTIONS }
    private var page: Page? = null
    private var generation = 0
    private val body = JPanel(BorderLayout(0, JBUI.scale(4))).apply {
        border = JBUI.Borders.empty(6, 6, 6, 6)
        isVisible = false
    }
    private val changesButton = if (combined) null else button("变更", AllIcons.Actions.Diff) {
        val open = page != Page.CHANGES
        clear()
        if (open) {
            page = Page.CHANGES
            revisions()
        }
    }
    private val closeButton = if (combined) null else button("收起", AllIcons.Actions.Collapseall) { clear() }
    var comparison: List<Change>? = null

    init {
        if (changesButton != null && closeButton != null) add(JPanel(BorderLayout()).apply {
            changesButton.toolTipText = "比较两个 Git 版本，追到调用方与测试"
            add(changesButton, BorderLayout.WEST)
            closeButton.isVisible = false
            add(closeButton, BorderLayout.EAST)
        }, BorderLayout.NORTH)
        add(body, BorderLayout.CENTER)
        getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(KeyStroke.getKeyStroke("ESCAPE"), "close")
        actionMap.put("close", object : AbstractAction() {
            override fun actionPerformed(e: ActionEvent) {
                clear()
                diagram.requestFocusInWindow()
            }
        })
        if (!combined) layers.openEvidence = { id ->
            clear()
            diagram.selectUnderstandingNode(id)
            page = Page.EVIDENCE
            materials(false)
        }
        val evidence = if (combined) null else diagram.onNodeSelected { if (page == Page.EVIDENCE) materials(false) }
        layers.showConnections = { open ->
            clear()
            if (open) {
                page = Page.CONNECTIONS
                val current = diagram.clusters.firstOrNull { diagram.currentNodeId in it.nodeIds }
                connections(listOfNotNull(current?.id))
            }
        }
        diagram.controls.refreshTools()
        layers.closeDock = {
            layers.openEvidence = null
            layers.showConnections = null
            evidence?.close()
            job?.close()
            generation++
        }
    }

    fun clear() {
        page = null
        job?.close()
        job = null
        generation++
        layers.changes = emptySet()
        layers.highlightedLink = null
        body.removeAll()
        body.isVisible = false
        refresh()
    }

    private fun refresh() {
        changesButton?.isSelected = page == Page.CHANGES
        closeButton?.isVisible = page == Page.EVIDENCE
        layers.connectionsOpen = page == Page.CONNECTIONS
        diagram.controls.refreshTools()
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
}
