package com.lessplain.tutorial.catalog

import com.intellij.icons.AllIcons
import com.intellij.openapi.Disposable
import com.intellij.openapi.project.Project
import com.intellij.ui.SearchTextField
import com.intellij.util.ui.JBUI
import com.lessplain.diagram.controls.PendingQuestionControl
import com.lessplain.ide.UnderstandingService
import com.lessplain.ide.results.UnifiedPendingHandoff
import com.lessplain.storage.TutorialReferenceTarget
import com.lessplain.tutorial.TutorialService
import com.lessplain.ui.canvas.EditorComposition
import com.lessplain.ui.components.PopupUi
import com.lessplain.ui.components.popupIconButton
import com.lessplain.ui.questions.showUnifiedPending
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.awt.event.ActionEvent
import java.awt.event.InputMethodEvent
import java.awt.event.InputMethodListener
import javax.swing.AbstractAction
import javax.swing.JPanel
import javax.swing.KeyStroke
import javax.swing.SwingUtilities
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener

/** 教程目录和引用选择器以同一棵树显示搜索结果。 */
internal class TutorialLibrary(
    project: Project,
    private val pick: ((TutorialReferenceTarget) -> Unit)? = null,
    removeReference: ((TutorialReferenceTarget) -> Unit)? = null,
) : JPanel(BorderLayout()), Disposable {
    private val service = project.getService(TutorialService::class.java)
    private val graphs = project.getService(UnderstandingService::class.java)
    private val handoff = if (pick == null) project.getService(UnifiedPendingHandoff::class.java) else null
    private val session = if (pick == null) service.catalogSession else TutorialCatalogSession({ null }, {})
    val search = SearchTextField()
    val composition = EditorComposition()
    var opened: () -> Unit = {}
    var onReferenceSelectionChanged: () -> Unit = {}
    internal val catalog = TutorialCatalogTree(service, session, pick, removeReference) { opened() }
    var onStepSelected: (String, String) -> Unit
        get() = catalog.onStepSelected
        set(value) { catalog.onStepSelected = value }

    private val searchButton = popupIconButton(AllIcons.Actions.Find, "搜索教程") { showSearch(!search.isVisible) }
    private val pending = PendingQuestionControl()
    private var disposed = false
    private var query = ""
    private val subscription = service.onChanged { refresh() }
    private val inboxSubscription = if (pick == null) graphs.onChanged(::refreshUnread) else null
    private val pendingSubscription = handoff?.subscribe {
        pending.update(handoff.items.size, { showUnifiedPending(pending.button, handoff) }, handoff.error)
    }

    init {
        preferredSize = JBUI.size(520, 400)
        border = JBUI.Borders.empty(PopupUi.GAP)
        add(catalog, BorderLayout.CENTER)
        search.textEditor.emptyText.text = "搜索教程标题或正文"
        search.textEditor.accessibleContext.accessibleName = "搜索教程标题或正文"
        if (pick == null) {
            search.isVisible = false
            catalog.installToolbar(JPanel(FlowLayout(FlowLayout.TRAILING, JBUI.scale(4), 0)).apply {
                add(searchButton)
                add(pending.button)
            }, search)
        } else add(search, BorderLayout.NORTH)
        search.textEditor.addInputMethodListener(object : InputMethodListener {
            override fun inputMethodTextChanged(event: InputMethodEvent) {
                val text = event.text
                composition.changed(if (text == null) 0 else text.endIndex - text.beginIndex, event.committedCharacterCount)
                if (!composition.active) SwingUtilities.invokeLater(::applySearch)
            }
            override fun caretPositionChanged(event: InputMethodEvent) = Unit
        })
        search.addDocumentListener(object : DocumentListener {
            override fun insertUpdate(event: DocumentEvent) = applySearch()
            override fun removeUpdate(event: DocumentEvent) = applySearch()
            override fun changedUpdate(event: DocumentEvent) = applySearch()
        })
        search.textEditor.addActionListener { if (!composition.active) catalog.openSelection() }
        if (pick == null) bind(search.textEditor, "ESCAPE", "closeTutorialSearch") {
            if (!composition.active) showSearch(false)
        }
        listOf("DOWN" to 1, "UP" to -1).forEach { (key, delta) ->
            bind(search.textEditor, key, "catalog.$key") { if (!composition.active) catalog.moveSelection(delta) }
        }
        bind(catalog.tree, "ctrl F", "tutorialSearch") { showSearch(true) }
        catalog.tree.addTreeSelectionListener { onReferenceSelectionChanged() }
        if (pick == null) refreshUnread()
        refresh()
    }

    private fun bind(component: javax.swing.JComponent, key: String, name: String, action: () -> Unit) {
        component.inputMap.put(KeyStroke.getKeyStroke(key), name)
        component.actionMap.put(name, object : AbstractAction() {
            override fun actionPerformed(event: ActionEvent) = action()
        })
    }

    private fun showSearch(visible: Boolean) {
        search.isVisible = visible
        if (visible) search.textEditor.requestFocusInWindow()
        else {
            search.text = ""
            catalog.tree.requestFocusInWindow()
        }
        revalidate()
        repaint()
    }

    private fun applySearch() {
        if (disposed || composition.active) return
        val next = search.text.trim()
        if (next == query) return
        query = next
        refresh()
    }

    private fun refreshUnread() {
        catalog.setUnread(graphs.resultInbox.pending().filter { it.tutorialId != null })
    }

    private fun refresh() {
        catalog.refresh(service.store.list(), query)
        onReferenceSelectionChanged()
    }

    fun setLinkedTargets(targets: Set<TutorialReferenceTarget>, expandMatches: Boolean = false) =
        catalog.setLinkedTargets(targets, expandMatches)

    fun scrollToFirstReference(targets: Set<TutorialReferenceTarget>) = catalog.scrollToFirstReference(targets)

    fun selectedReferences(): Set<TutorialReferenceTarget>? = catalog.selectedReferences()

    fun ancestorFolders(tutorialId: String): List<String> = catalog.ancestorFolders(tutorialId)

    fun revealReference(target: TutorialReferenceTarget) {
        search.text = ""
        catalog.revealReference(target)
    }

    fun selectReference(target: TutorialReferenceTarget) {
        search.text = ""
        catalog.selectReference(target)
    }

    fun continueIn(item: CatalogItem, delta: Int) {
        search.text = ""
        catalog.continueIn(item, delta)
    }

    fun saveViewport() = catalog.saveViewport()

    override fun dispose() {
        disposed = true
        catalog.close()
        subscription.close()
        pendingSubscription?.close()
        inboxSubscription?.close()
    }
}
