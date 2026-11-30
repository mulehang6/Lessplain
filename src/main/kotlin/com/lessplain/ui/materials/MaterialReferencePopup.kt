package com.lessplain.ui.materials

import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.popup.JBPopupListener
import com.intellij.openapi.ui.popup.LightweightWindowEvent
import com.intellij.ui.awt.RelativePoint
import com.intellij.util.ui.JBUI
import com.lessplain.core.LatestBackgroundRead
import com.lessplain.ide.UnderstandingService
import com.lessplain.storage.*
import com.lessplain.tutorial.TutorialService
import com.lessplain.tutorial.catalog.TutorialLibrary
import com.lessplain.tutorial.reading.referenceTitle
import com.lessplain.ui.components.PopupUi
import com.lessplain.ui.components.nativePopupBuilder
import java.awt.BorderLayout
import java.awt.Component
import java.awt.Point
import javax.swing.JLabel
import javax.swing.JPanel

internal fun showMaterialReferences(project: Project, anchor: Component, point: Point?, owner: MaterialReferenceTarget) {
    if (!anchor.isShowing || project.isDisposed) return
    val content = MaterialReferencePopup(project, owner)
    val popup = nativePopupBuilder(content, content.focusTarget, "材料引用", cancelOnOutside = true, useCustomMask = false)
        .setResizable(true)
        .createPopup()
    content.closePopup = popup::cancel
    popup.addListener(object : JBPopupListener {
        override fun onClosed(event: LightweightWindowEvent) = content.close()
    })
    try {
        if (point == null) popup.showUnderneathOf(anchor)
        else popup.show(RelativePoint(anchor, point))
        content.refresh()
    } catch (failure: Throwable) {
        popup.cancel()
        content.close()
        throw failure
    }
}

/** 引用状态显示在目录行或图节点上。 */
private class MaterialReferencePopup(project: Project, private val owner: MaterialReferenceTarget) :
    JPanel(BorderLayout(JBUI.scale(PopupUi.GAP), JBUI.scale(PopupUi.GAP))), AutoCloseable {
    private val graphs = project.getService(UnderstandingService::class.java)
    private val tutorials = project.getService(TutorialService::class.java)
    private var tutorialTargets: Set<TutorialReferenceTarget> = emptySet()
    private var targetsLoaded = false
    private val catalog = if (owner is GraphReferenceTarget) TutorialLibrary(project,
        pick = { chooseTutorial(owner, it) },
        removeReference = if (writable) ({ target -> change(MaterialReference(owner, target), add = false) }) else null,
    ) else null
    private val graphPicker = if (owner is TutorialReferenceTarget) ReferenceGraphPicker(graphs, owner, { writable },
        tutorials::referenceTitle, ::change, ::openNode, ::openTutorial,
    ) else null
    val focusTarget = catalog?.search?.textEditor ?: requireNotNull(graphPicker).focusTarget
    private val feedback = JLabel()
    var closePopup: () -> Unit = {}
    private var closed = false
    private val writable get() = !graphs.readOnly && !tutorials.store.readOnly
    private val subscription = graphs.onChanged(::refresh)
    private val reader = LatestBackgroundRead<List<MaterialReference>>(graphs::readBackground) { result ->
        result.onSuccess { links ->
            tutorialTargets = links.mapTo(mutableSetOf()) { it.tutorial }
            catalog?.setLinkedTargets(tutorialTargets)
            targetsLoaded = true
        }.onFailure { feedback.text = it.message ?: "无法加载引用" }
    }

    init {
        preferredSize = if (catalog == null) JBUI.size(850, 470) else JBUI.size(560, 420)
        border = JBUI.Borders.empty(PopupUi.PADDING)
        add(catalog ?: requireNotNull(graphPicker), BorderLayout.CENTER)
        if (catalog != null) {
            feedback.text = if (writable) "双击或按 Enter 添加或打开引用" else "当前项目只读"
            add(feedback, BorderLayout.SOUTH)
        }
    }

    fun refresh() {
        if (owner is GraphReferenceTarget) reader.request { graphs.repository.materialReferences(owner) }
        else graphPicker?.refreshReferences()
    }

    private fun chooseTutorial(owner: GraphReferenceTarget, target: TutorialReferenceTarget) {
        if (!targetsLoaded) return
        if (target in tutorialTargets) openTutorial(target) else change(MaterialReference(owner, target), add = true)
    }

    private fun openTutorial(target: TutorialReferenceTarget) {
        if (tutorials.referenceTitle(target) == null) {
            showFeedback("教程位置已不存在")
            return
        }
        closePopup()
        tutorials.navigation.revealReference(target)
    }

    private fun openNode(target: GraphReferenceTarget) {
        closePopup()
        graphs.openGraphReference(target)
    }

    private fun change(reference: MaterialReference, add: Boolean) {
        if (!writable) return
        if (add && tutorials.referenceTitle(reference.tutorial) == null) {
            showFeedback("教程位置已不存在")
            return
        }
        graphs.readBackground({
            if (add) graphs.repository.addMaterialReference(reference)
            else graphs.repository.removeMaterialReference(reference)
        }) { result ->
            result.onSuccess { graphs.notifyChanged() }
                .onFailure { if (!closed) showFeedback(it.message ?: "无法保存引用") }
        }
    }

    private fun showFeedback(message: String) {
        if (catalog == null) graphs.contentActions.notifyQuestionCopy(message, true) else feedback.text = message
    }

    override fun close() {
        if (closed) return
        closed = true
        subscription.close()
        reader.close()
        catalog?.dispose()
        graphPicker?.close()
    }
}
