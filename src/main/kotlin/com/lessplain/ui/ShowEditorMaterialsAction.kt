package com.lessplain.ui

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.ScrollType
import com.intellij.openapi.editor.markup.HighlighterLayer
import com.intellij.openapi.editor.markup.HighlighterTargetArea
import com.intellij.openapi.editor.markup.RangeHighlighter
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.ui.popup.JBPopup
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.ui.popup.JBPopupListener
import com.intellij.openapi.ui.popup.LightweightWindowEvent
import com.intellij.openapi.util.Key
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.JBUI
import com.lessplain.ide.UnderstandingService
import com.lessplain.ide.inlay.SourceSweepAnimation
import com.lessplain.ide.inlay.SourceSweepRenderer
import com.lessplain.ide.source.ResolvedMaterialHit
import com.lessplain.ide.source.SourceMaterialIndex
import com.lessplain.ide.uiRead
import com.lessplain.storage.GraphReferenceTarget
import com.lessplain.storage.TutorialReferenceTarget
import com.lessplain.tutorial.TutorialService
import java.awt.BorderLayout
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.AbstractAction
import javax.swing.JButton
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.KeyStroke
import javax.swing.Timer

class ShowEditorMaterialsAction : DumbAwareAction("查看 Lessplain 关联材料") {
    override fun getActionUpdateThread() = ActionUpdateThread.EDT

    override fun update(event: AnActionEvent) {
        val editor = event.getData(CommonDataKeys.EDITOR)
        val index = event.project?.getServiceIfCreated(SourceMaterialIndex::class.java)
        val size = if (editor == null || editor.project != event.project) 0 else index?.hits(editor)?.size ?: 0
        event.presentation.isEnabledAndVisible = size > 0
        if (size > 0) event.presentation.text = "查看 Lessplain 关联材料（$size）"
    }

    override fun actionPerformed(event: AnActionEvent) {
        val editor = event.getData(CommonDataKeys.EDITOR) ?: return
        val index = event.project?.getServiceIfCreated(SourceMaterialIndex::class.java) ?: return
        showEditorMaterials(editor, index.hits(editor))
    }
}

private val MATERIAL_POPUP = Key.create<JBPopup>("lessplain.source.material.popup")

internal fun showEditorMaterials(editor: Editor, hits: List<ResolvedMaterialHit>) {
    if (hits.isEmpty() || editor.isDisposed) return
    val from = editor.selectionModel.selectionStart
    val to = editor.selectionModel.selectionEnd
    val rows = JBList(hits.sortedBy { it.range.startOffset > to || it.range.endOffset <= from })
    rows.selectedIndex = 0
    val renderer = javax.swing.DefaultListCellRenderer()
    rows.cellRenderer = javax.swing.ListCellRenderer { owner, item, index, selected, focused ->
        renderer.getListCellRendererComponent(owner, item.displayText(), index, selected, focused)
    }
    val scroll = JBScrollPane(rows).apply { preferredSize = JBUI.size(420, (hits.size * 27 + 12).coerceAtMost(280)) }
    val popup = JBPopupFactory.getInstance().createComponentPopupBuilder(scroll, rows)
        .setTitle("Lessplain 关联材料").setRequestFocus(true).createPopup()
    val highlight = MaterialHighlight(editor)
    val stamp = editor.document.modificationStamp
    fun openSelected() {
        val hit = rows.selectedValue ?: return
        popup.cancel()
        openMaterial(editor, hit)
    }
    val hover = object : MouseAdapter() {
        override fun mouseMoved(event: MouseEvent) {
            val index = rows.locationToIndex(event.point)
            val hit = hits.getOrNull(index)?.takeIf { rows.getCellBounds(index, index)?.contains(event.point) == true }
                ?.let { rows.model.getElementAt(index) }
            if (stamp == editor.document.modificationStamp) highlight.show(hit)
        }
        override fun mouseExited(event: MouseEvent) = highlight.show(null)
        override fun mouseClicked(event: MouseEvent) {
            val index = rows.locationToIndex(event.point)
            if (javax.swing.SwingUtilities.isLeftMouseButton(event) && rows.getCellBounds(index, index)?.contains(event.point) == true) {
                rows.selectedIndex = index
                openSelected()
            }
        }
    }
    rows.addMouseMotionListener(hover)
    rows.addMouseListener(hover)
    rows.inputMap.put(KeyStroke.getKeyStroke("ENTER"), "openMaterial")
    rows.actionMap.put("openMaterial", object : AbstractAction() {
        override fun actionPerformed(event: java.awt.event.ActionEvent) = openSelected()
    })
    showMaterialPopup(editor, popup, highlight)
    popup.showInBestPositionFor(editor)
}

internal fun showEditorMaterialCard(editor: Editor, hit: ResolvedMaterialHit) {
    if (editor.isDisposed || hit.range.endOffset > editor.document.textLength) return
    editor.caretModel.moveToOffset(hit.range.startOffset)
    editor.selectionModel.removeSelection()
    editor.scrollingModel.scrollToCaret(ScrollType.MAKE_VISIBLE)
    lateinit var popup: JBPopup
    val open = JButton("在工具窗口打开").apply {
        addActionListener { popup.cancel(); openMaterial(editor, hit) }
    }
    val card = JPanel(BorderLayout(JBUI.scale(8), JBUI.scale(6))).apply {
        border = JBUI.Borders.empty(8)
        add(JLabel(hit.displayText()).apply { putClientProperty("html.disable", true) }, BorderLayout.CENTER)
        add(open, BorderLayout.SOUTH)
    }
    popup = JBPopupFactory.getInstance().createComponentPopupBuilder(card, open).setRequestFocus(false).createPopup()
    val highlight = MaterialHighlight(editor)
    showMaterialPopup(editor, popup, highlight)
    highlight.show(hit, transient = true)
    popup.showInBestPositionFor(editor)
}

private fun showMaterialPopup(editor: Editor, popup: JBPopup, highlight: MaterialHighlight) {
    editor.getUserData(MATERIAL_POPUP)?.cancel()
    editor.putUserData(MATERIAL_POPUP, popup)
    popup.addListener(object : JBPopupListener {
        override fun onClosed(event: LightweightWindowEvent) {
            highlight.close()
            if (editor.getUserData(MATERIAL_POPUP) === popup) editor.putUserData(MATERIAL_POPUP, null)
        }
    })
}

private fun openMaterial(editor: Editor, hit: ResolvedMaterialHit) {
    val project = editor.project ?: return
    uiRead {
        when (val target = hit.ref.target) {
            is GraphReferenceTarget -> project.getService(UnderstandingService::class.java).openGraphReference(target)
            is TutorialReferenceTarget -> project.getService(TutorialService::class.java).let { it.attempt { it.navigation.revealReference(target) } }
        }
    }
}

private fun ResolvedMaterialHit.displayText(): String {
    val kind = if (ref.target is GraphReferenceTarget) "图" else "教程"
    return listOf(kind, ref.title, ref.location).filter(String::isNotBlank).joinToString(" · ").take(120)
}

private class MaterialHighlight(private val editor: Editor) : AutoCloseable {
    private var current: ResolvedMaterialHit? = null
    private var mark: RangeHighlighter? = null
    private val animation = SourceSweepAnimation { editor.contentComponent.repaint() }
    private val timer = Timer(900) { show(null) }.apply { isRepeats = false }

    fun show(hit: ResolvedMaterialHit?, transient: Boolean = false) {
        if (current == hit) return
        current = hit
        mark?.dispose()
        mark = null
        timer.stop()
        if (hit == null || editor.isDisposed || hit.range.endOffset > editor.document.textLength) return
        mark = editor.markupModel.addRangeHighlighter(hit.range.startOffset, hit.range.endOffset, HighlighterLayer.SELECTION - 1,
            null, HighlighterTargetArea.EXACT_RANGE).apply { customRenderer = SourceSweepRenderer { animation.progress } }
        animation.start()
        if (transient) timer.start()
    }

    override fun close() {
        show(null)
        animation.close()
    }
}
