package com.lessplain.ui

import com.lessplain.core.BackgroundReadDispatch
import com.lessplain.ide.UnderstandingService
import com.lessplain.ide.canvas.PanelPage
import com.lessplain.model.UnderstandingRecord
import com.lessplain.storage.GraphReferenceTarget
import com.lessplain.storage.MaterialReference
import com.lessplain.storage.TutorialReferenceKind
import com.lessplain.storage.TutorialReferenceTarget
import com.lessplain.storage.materialReferences
import com.lessplain.tutorial.TutorialService
import com.lessplain.tutorial.catalog.TutorialLibrary
import com.lessplain.tutorial.reading.referenceTitle
import com.lessplain.ui.canvas.PanelCanvasView
import com.lessplain.ui.materials.primaryTutorialReference

/** 分屏联动同时拥有引用标记、反馈保护和反向读取的生命周期。 */
internal class GraphTutorialSplitBinding(
    private val service: UnderstandingService,
    private val tutorials: TutorialService,
    private val canvas: () -> PanelCanvasView?,
    private val library: () -> TutorialLibrary?,
    private val tutorialLibrary: () -> TutorialLibrary,
    private val references: () -> List<MaterialReference>,
    private val readLinkedGraph: BackgroundReadDispatch<Pair<GraphReferenceTarget, UnderstandingRecord>?> = service::readBackground,
) : AutoCloseable {
    private var disposed = false
    private var revealedReferenceScope: GraphReferenceTarget? = null
    private var syncedGraph: GraphReferenceTarget? = null
    private var syncingSplitStep = false
    private var reverseSync: AutoCloseable? = null

    fun graphSelectionChanged(scope: GraphReferenceTarget) {
        if (!syncingSplitStep) {
            cancelReverseSync()
            syncTutorial(scope)
        }
        refresh(scope)
    }

    fun syncTutorial(scope: GraphReferenceTarget) {
        if (syncingSplitStep || !service.panelDisplay.split || service.panelDisplay.graphPage != PanelPage.CANVAS || syncedGraph == scope) return
        val target = primaryTutorialReference(references(), scope) { tutorials.referenceTitle(it) != null }
        if (target == null) {
            syncedGraph = null
            return
        }
        syncedGraph = scope
        syncingSplitStep = true
        try {
            if (service.panelTutorialId != null) service.showTutorialPage(activate = false)
            tutorialLibrary().selectReference(target)
        } finally { syncingSplitStep = false }
    }

    fun syncGraph(id: String, stepId: String) {
        val display = service.panelDisplay
        if (syncingSplitStep || !display.split) return
        cancelReverseSync()
        val splitRevision = display.splitRevision
        val step = TutorialReferenceTarget(TutorialReferenceKind.STEP, id, stepId)
        val file = TutorialReferenceTarget(TutorialReferenceKind.FILE, id)
        val folders = (library()?.ancestorFolders(id) ?: tutorials.catalog.folderAncestors(id))
            .map { TutorialReferenceTarget(TutorialReferenceKind.FOLDER, it) }
        val visibleTargets = canvas()?.referenceNodes?.values.orEmpty().toSet()
        reverseSync = readLinkedGraph({
            val target = sequenceOf(file).plus(folders).plus(step)
                .flatMap { service.repository.materialReferences(it).asSequence() }
                .filter { it.graph.nodeId != null }
                .minWithOrNull(compareBy({ it.graph !in visibleTargets }, { it.tutorial == step }))?.graph
            target?.let {
                val record = service.storage.loadRecord(it.recordId)
                if (service.storage.browse(record.id) == null) {
                    service.storage.rememberBrowse(record.id, service.storage.loadBrowse(record.id))
                }
                it to record
            }
        }) { result ->
            reverseSync = null
            if (!disposed && display.split && splitRevision == display.splitRevision) {
                result.onSuccess { destination ->
                    destination?.let { (target, record) -> selectLinkedGraph(target, record) }
                }.onFailure(service::storageFailed)
            }
        }
    }

    private fun selectLinkedGraph(target: GraphReferenceTarget, record: UnderstandingRecord) {
        if (record.id == service.activeRecordId && target.nodeId == service.activeNodeId) return
        syncedGraph = target
        syncingSplitStep = true
        try {
            if (service.panelDisplay.graphPage == PanelPage.CANVAS && target in canvas()?.referenceNodes?.values.orEmpty()) {
                service.select(record, target.nodeId, navigateSource = false)
            } else service.showRoot(record, target.nodeId, activatePane = false)
        } finally { syncingSplitStep = false }
    }

    /** 同步引用标记和目录可见位置。 */
    fun refresh(selection: GraphReferenceTarget? = null) {
        if (!service.panelDisplay.split) cancelReverseSync()
        val view = canvas()
        if (!service.panelDisplay.split || service.panelDisplay.graphPage != PanelPage.CANVAS || view?.isVisible != true) {
            library()?.setLinkedTargets(emptySet())
            view?.diagram?.setReferencedNodes(emptySet())
            revealedReferenceScope = null
            syncedGraph = null
            return
        }
        val links = references()
        val scope = selection?.takeIf { it in view.referenceNodes.values } ?: view.referenceScope
        val targets = setOfNotNull(scope?.let { selected ->
            primaryTutorialReference(links, selected) { tutorials.referenceTitle(it) != null }
        })
        library()?.setLinkedTargets(targets)
        val showingDirectory = service.panelTutorialId == null
        val reveal = scope.takeIf { showingDirectory && targets.isNotEmpty() }
        val shouldReveal = reveal != null && reveal != revealedReferenceScope
        revealedReferenceScope = reveal
        if (shouldReveal) library()?.scrollToFirstReference(targets)

        val selected = if (showingDirectory) library()?.selectedReferences()
            else service.panelTutorialId?.let { setOf(TutorialReferenceTarget(TutorialReferenceKind.FILE, it)) }
        val graphTargets = links.filter { link ->
            selected == null || link.tutorial in selected ||
                link.tutorial.kind == TutorialReferenceKind.STEP &&
                TutorialReferenceTarget(TutorialReferenceKind.FILE, link.tutorial.id) in selected
        }.mapTo(hashSetOf()) { it.graph }
        view.diagram.setReferencedNodes(view.referenceNodes.filterValues { it in graphTargets }.keys)
    }

    private fun cancelReverseSync() {
        reverseSync?.close()
        reverseSync = null
    }

    override fun close() {
        disposed = true
        cancelReverseSync()
    }
}
