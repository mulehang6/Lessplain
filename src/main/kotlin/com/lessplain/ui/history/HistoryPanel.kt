package com.lessplain.ui.history

import com.intellij.ui.SearchTextField
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import com.lessplain.ide.UnderstandingService
import com.lessplain.ui.components.CanvasUiFonts
import com.lessplain.ui.components.UnderstandingUiMetrics
import com.lessplain.ui.components.popup.PopupUi
import java.awt.BorderLayout
import java.awt.event.InputMethodEvent
import java.awt.event.InputMethodListener
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.Timer
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener

/** 搜索组件在异步读取期间始终存活，输入法提交后才搜索；更新只修改列表和分页。 */
internal class HistoryPanel(
    private val service: UnderstandingService,
    initialQuery: String = "",
    chooseGraph: ((String) -> Unit)? = null,
    private val queryChanged: (String) -> Unit,
) : JPanel(BorderLayout(0, JBUI.scale(PopupUi.GAP))), AutoCloseable {
    val search = SearchTextField()
    val records = RecordListPanel(service, allowDeletion = chooseGraph == null) { item ->
        if (chooseGraph != null) item.recordId?.let(chooseGraph)
        else if (item.pending != null) service.showResult(item.pending)
        else item.recordId?.let { service.openGraphReference(com.lessplain.storage.search.GraphReferenceTarget(it)) }
    }
    val paging = HistoryPagingPanel()
    private val heading = JLabel(if (chooseGraph == null) "图历史" else "选择图")
    private val readOnly = JLabel("此项目已在另一 IDE 实例中打开，当前只读")
    private var composing = false
    private var closed = false
    private var query = initialQuery
    private val manager = com.intellij.openapi.fileEditor.FileEditorManager.getInstance(service.project)
    private val currentFile = com.intellij.ui.components.JBCheckBox("当前文件")
    private var filePath = relativePath(manager.selectedFiles.firstOrNull())
    val filterFilePath get() = filePath.takeIf { currentFile.isSelected }
    private val editorChanges = service.project.messageBus.connect()

    private fun relativePath(file: com.intellij.openapi.vfs.VirtualFile?): String? {
        if (file == null || !file.isInLocalFileSystem) return null
        val root = java.nio.file.Path.of(requireNotNull(service.project.basePath)).toAbsolutePath().normalize()
        return com.lessplain.ide.source.projectSourcePath(root, file.path)
    }

    private val debounce = Timer(180) { submitQuery() }.apply { isRepeats = false }
    private val fonts = CanvasUiFonts(listOf(heading, readOnly)) { heading.font = UIUtil.getLabelFont().deriveFont(java.awt.Font.BOLD) }
    init {
        border = JBUI.Borders.empty(UnderstandingUiMetrics.PAGE_PADDING)
        search.text = initialQuery
        search.textEditor.emptyText.text = "搜索标题或问题"
        heading.font = UIUtil.getLabelFont().deriveFont(java.awt.Font.BOLD)
        readOnly.isVisible = service.readOnly
        add(JPanel(BorderLayout(0, JBUI.scale(PopupUi.GAP))).apply {
            add(heading, BorderLayout.NORTH); add(search, BorderLayout.CENTER); add(readOnly, BorderLayout.SOUTH)
            if (chooseGraph == null) add(currentFile, BorderLayout.EAST)
        }, BorderLayout.NORTH)
        currentFile.isEnabled = filePath != null
        currentFile.addActionListener { queryChanged(query) }
        editorChanges.subscribe(com.intellij.openapi.fileEditor.FileEditorManagerListener.FILE_EDITOR_MANAGER,
            object : com.intellij.openapi.fileEditor.FileEditorManagerListener {
                override fun selectionChanged(event: com.intellij.openapi.fileEditor.FileEditorManagerEvent) {
                    val previous = filterFilePath
                    filePath = relativePath(event.newFile)
                    currentFile.isEnabled = filePath != null
                    if (previous != filterFilePath) queryChanged(query)
                }
            })
        add(records, BorderLayout.CENTER); add(paging, BorderLayout.SOUTH)
        search.addDocumentListener(object : DocumentListener {
            override fun insertUpdate(event: DocumentEvent) { debounce.restart() }
            override fun removeUpdate(event: DocumentEvent) { debounce.restart() }
            override fun changedUpdate(event: DocumentEvent) { debounce.restart() }
        })
        search.textEditor.addInputMethodListener(object : InputMethodListener {
            override fun inputMethodTextChanged(event: InputMethodEvent) {
                val text = event.text
                composing = text != null && text.endIndex - text.beginIndex > event.committedCharacterCount
                if (composing) debounce.stop() else debounce.restart()
            }
            override fun caretPositionChanged(event: InputMethodEvent) = Unit
        })
        search.textEditor.addActionListener { submitQuery() }
    }
    internal fun submitQuery() {
        debounce.stop()
        if (closed || composing || query == search.text) return
        query = search.text
        queryChanged(query)
    }
    fun update(result: Result<HistoryPage>?, page: Int, back: () -> Unit, forward: () -> Unit) {
        readOnly.isVisible = service.readOnly
        val data = result?.getOrNull()
        records.records(data?.records.orEmpty(), data?.unread.orEmpty(), data?.summaries.orEmpty(),
            data?.folders ?: HistoryFolderPage())
        records.list.emptyText.text = when {
            result == null -> "正在搜索…"
            result.isFailure -> "历史无法加载：${result.exceptionOrNull()?.message}"
            else -> "暂无记录"
        }
        paging.update(page, data?.hasNext == true, back, forward)
        paging.previousButton.isEnabled = data != null && page > 0
    }
    override fun close() { closed = true; editorChanges.disconnect(); debounce.stop(); records.close(); fonts.close() }
}
