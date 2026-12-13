package com.lessplain.ide.source

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.components.Service
import com.intellij.openapi.editor.Document
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.editor.EditorKind
import com.intellij.openapi.editor.event.DocumentEvent
import com.intellij.openapi.editor.event.DocumentListener
import com.intellij.openapi.editor.event.EditorFactoryEvent
import com.intellij.openapi.editor.event.EditorFactoryListener
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiDocumentManager
import com.intellij.util.concurrency.AppExecutorUtil
import com.lessplain.core.LatestBackgroundRead
import com.lessplain.ide.UnderstandingService
import com.lessplain.model.SourceAnchor
import com.lessplain.model.UnderstandingRecord
import com.lessplain.storage.GraphReferenceTarget
import com.lessplain.storage.MaterialReferenceTarget
import com.lessplain.storage.TutorialReferenceKind
import com.lessplain.storage.TutorialReferenceTarget
import com.lessplain.storage.sourceRecords
import com.lessplain.tutorial.TutorialService
import com.lessplain.tutorial.markdown.tutorialSteps
import java.nio.file.Path
import javax.swing.Timer
import org.jetbrains.concurrency.CancellablePromise

internal data class IndexedMaterialRef(
    val target: MaterialReferenceTarget,
    val title: String,
    val location: String,
    val anchor: SourceAnchor,
)

internal data class ResolvedMaterialHit(val ref: IndexedMaterialRef, val range: TextRange)
private data class ResolvedMaterialFile(val stamp: Long, val hits: List<ResolvedMaterialHit>)

/** 动作只读按文档版本发布的偏移快照。库存与解析分别在后台更新。 */
@Service(Service.Level.PROJECT)
internal class SourceMaterialIndex(private val project: Project) : Disposable {
    private val graphs = project.getService(UnderstandingService::class.java)
    private val root = Path.of(requireNotNull(project.basePath)).toAbsolutePath().normalize()
    private val editors = mutableSetOf<Editor>()
    private var materials = emptyMap<String, List<IndexedMaterialRef>>()
    @Volatile private var resolved = emptyMap<Document, ResolvedMaterialFile>()
    private var resolving: CancellablePromise<Map<Document, ResolvedMaterialFile>>? = null
    private val documentsChanged = Timer(140) { resolveOpenFiles() }.apply { isRepeats = false }
    private val materialsChanged: Timer = Timer(140) { loadMaterials() }.apply { isRepeats = false }
    private var tutorialChanges: AutoCloseable? = null
    private val loader = LatestBackgroundRead<Map<String, List<IndexedMaterialRef>>>(graphs::readBackground) { result ->
        result.onSuccess { next ->
            if (tutorialChanges == null) {
                tutorialChanges = project.getServiceIfCreated(TutorialService::class.java)?.onChanged { materialsChanged.restart() }
                if (tutorialChanges != null) materialsChanged.restart()
            }
            if (materials != next) {
                materials = next
                resolved = emptyMap()
                resolveOpenFiles()
            }
        }.onFailure { com.intellij.openapi.diagnostic.Logger.getInstance(SourceMaterialIndex::class.java).warn("无法读取关联材料", it) }
    }
    private val graphChanges = graphs.onChanged { materialsChanged.restart() }

    init {
        val factory = EditorFactory.getInstance()
        factory.allEditors.forEach(::track)
        factory.addEditorFactoryListener(object : EditorFactoryListener {
            override fun editorCreated(event: EditorFactoryEvent) = track(event.editor)
            override fun editorReleased(event: EditorFactoryEvent) {
                if (editors.remove(event.editor)) { documentsChanged.restart(); materialsChanged.restart() }
            }
        }, this)
        factory.eventMulticaster.addDocumentListener(object : DocumentListener {
            override fun documentChanged(event: DocumentEvent) { documentsChanged.restart() }
        }, this)
        materialsChanged.start()
    }

    fun track(editor: Editor) {
        if (editor.editorKind == EditorKind.MAIN_EDITOR && editor.project == project && editors.add(editor)) {
            documentsChanged.restart()
            materialsChanged.restart()
        }
    }

    fun hits(editor: Editor): List<ResolvedMaterialHit> =
        if (editor.isDisposed || editor.editorKind != EditorKind.MAIN_EDITOR || editor.project != project) emptyList()
        else resolved[editor.document]?.takeIf { it.stamp == editor.document.modificationStamp }?.hits.orEmpty()

    private fun loadMaterials() {
        val paths = editors.filterNot(Editor::isDisposed).mapNotNull { editor ->
            FileDocumentManager.getInstance().getFile(editor.document)?.path?.let { projectSourcePath(root, it) }
        }.toSet()
        loader.request { materialsFor(paths) }
    }

    private fun materialsFor(paths: Set<String>): Map<String, List<IndexedMaterialRef>> {
        // 通过后端读取初始化教程存储，编辑器打开时只创建动作。
        val tutorials = project.getService(TutorialService::class.java)
        val graphRefs = graphs.repository.sourceRecords(paths).flatMap(::graphMaterials)
        val tutorialRefs = tutorials.store.list().flatMap { record ->
            val steps = tutorialSteps(record.markdown)
            val bound = steps.mapNotNull { it.sourceId }.toSet()
            val entries = steps.mapNotNull { step -> step.sourceId?.let { Triple(it, step.id, TutorialReferenceKind.STEP) } } +
                record.sourceIds.filterNot(bound::contains).map { Triple(it, "", TutorialReferenceKind.FILE) }
            entries.mapNotNull { (sourceId, stepId, kind) ->
                val source = com.lessplain.core.cancellationAwareResult { tutorials.store.source(sourceId) }.getOrNull()
                    ?: return@mapNotNull null
                IndexedMaterialRef(TutorialReferenceTarget(kind, record.id, stepId), record.title, stepId,
                    SourceAnchor(source.path, null, source.context, source.version, focusStart = source.start, focusEnd = source.end))
            }
        }
        return (graphRefs + tutorialRefs).groupBy { materialPathKey(it.anchor.path) }
    }

    private fun resolveOpenFiles() {
        resolving?.cancel()
        val documents = editors.filterNot(Editor::isDisposed).map(Editor::getDocument).distinct()
        val snapshot = materials
        val previous = resolved
        resolving = ReadAction.nonBlocking<Map<Document, ResolvedMaterialFile>> {
            documents.mapNotNull { document ->
                val path = FileDocumentManager.getInstance().getFile(document)?.path ?: return@mapNotNull null
                val relative = projectSourcePath(root, path) ?: return@mapNotNull null
                val refs = snapshot[materialPathKey(relative)] ?: return@mapNotNull null
                val stamp = document.modificationStamp
                val cached = previous[document]?.takeIf { it.stamp == stamp }
                document to (cached ?: ResolvedMaterialFile(stamp, resolveMaterials(project, document, refs)))
            }.toMap()
        }.withDocumentsCommitted(project).expireWith(this).finishOnUiThread(ModalityState.any()) {
            if (materials === snapshot) resolved = it
        }.submit(AppExecutorUtil.getAppExecutorService())
    }

    override fun dispose() {
        materialsChanged.stop()
        documentsChanged.stop()
        graphChanges.close()
        tutorialChanges?.close()
        loader.close()
        resolving?.cancel()
        resolved = emptyMap()
        editors.clear()
    }
}

internal fun projectSourcePath(root: Path, path: String): String? {
    val target = Path.of(path).toAbsolutePath().normalize()
    return if (target.startsWith(root)) root.relativize(target).toString().replace('\\', '/') else null
}

private fun materialPathKey(path: String): String = Path.of(path.replace('\\', '/')).normalize().toString()
    .replace('\\', '/').let { if (com.intellij.openapi.util.SystemInfo.isWindows) it.lowercase() else it }

private fun graphMaterials(record: UnderstandingRecord): List<IndexedMaterialRef> = buildList {
    val title = record.displayTitle ?: record.question
    val evidence = record.graph.evidence.associateBy { it.id }
    fun addAnchor(anchor: SourceAnchor?, nodeId: String?, label: String) {
        if (anchor != null) add(IndexedMaterialRef(GraphReferenceTarget(record.id, nodeId), title, label, anchor))
    }
    record.graph.nodes.forEach { node ->
        addAnchor(node.anchor, node.id, node.label)
        node.evidenceIds.mapNotNull(evidence::get).forEach { item ->
            addAnchor(item.anchor, node.id, node.label)
            item.dependencies.forEach { addAnchor(it, node.id, node.label) }
        }
    }
    val referenced = record.graph.nodes.flatMap { it.evidenceIds }.toSet()
    record.graph.evidence.filterNot { it.id in referenced }.forEach { item ->
        addAnchor(item.anchor, null, item.note.orEmpty())
        item.dependencies.forEach { addAnchor(it, null, item.note.orEmpty()) }
    }
}.distinct()

private fun resolveMaterials(project: Project, document: Document, refs: List<IndexedMaterialRef>): List<ResolvedMaterialHit> {
    val text = document.text
    val psi = PsiDocumentManager.getInstance(project).getPsiFile(document)
    val symbols = mutableMapOf<String, List<Int>>()
    return refs.mapNotNull { ref ->
        val anchor = ref.anchor
        val located = matchAnchorText(anchor, text, { symbolPathAt(psi?.findElementAt(it)) }) { symbol ->
            symbols.getOrPut(symbol) { functionOffsetsForSymbol(psi, symbol) }
        }
        val start = located.offset ?: return@mapNotNull null
        val end = if (located.evidence == EvidenceStatus.CHANGED) document.getLineEndOffset(document.getLineNumber(start))
            else start + anchor.focusedText.length
        if (start < 0 || end <= start || end > text.length) null
        else ResolvedMaterialHit(ref, TextRange(start, end))
    }.distinctBy { it.ref.target to it.range }.sortedBy { it.range.startOffset }
}

internal fun nextMaterialHit(hits: List<ResolvedMaterialHit>, offset: Int, forward: Boolean): ResolvedMaterialHit? =
    if (forward) hits.firstOrNull { it.range.startOffset > offset } ?: hits.firstOrNull()
    else hits.lastOrNull { it.range.startOffset < offset } ?: hits.lastOrNull()
