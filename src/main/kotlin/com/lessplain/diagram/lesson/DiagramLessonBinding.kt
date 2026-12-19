package com.lessplain.diagram.lesson

import com.lessplain.diagram.UnderstandingDiagram
import com.lessplain.diagram.interaction.selectUnderstandingNode
import com.lessplain.ide.UnderstandingService
import com.lessplain.ide.uiRead
import com.lessplain.storage.GraphReferenceTarget
import com.lessplain.storage.graphMaterialReferences
import com.lessplain.tutorial.TutorialService
import com.lessplain.tutorial.catalog.tutorialOutline
import com.lessplain.tutorial.reading.LinkedStepNavigation
import com.lessplain.tutorial.reading.TutorialReadingSession
import javax.swing.Timer

/** 引用来自原图节点，包括追问画布中映射回的节点。目录只读取现有教材，不创建副本。 */
internal class DiagramLessonBinding(
    private val diagram: UnderstandingDiagram,
    private val service: UnderstandingService,
    private val sources: Map<String, GraphReferenceTarget>,
) : AutoCloseable {
    private val tutorials = service.project.getService(TutorialService::class.java)
    private val lessons = diagram.lessons
    private var request: AutoCloseable? = null
    private var version = 0
    private var session: TutorialReadingSession? = null
    private var outlines = emptyMap<String, List<OutlineRow>>()
    private val progress = mutableMapOf<String, ReadingPoint>()
    private val refresh = Timer(180) { reload() }.apply { isRepeats = false }
    private val graphChanges = service.onChanged { refresh.restart() }
    private val edits = tutorials.onChanged { refresh.restart() }
    private val selection = diagram.onNodeSelected { id ->
        if (lessons.size?.node?.let { it != id } == true) collapse()
    }

    init {
        lessons.activate = { hit -> tutorials.attempt { activate(hit) } }
        reload()
    }

    private fun reload() {
        if (diagram.disposed) return
        request?.close()
        val generation = ++version
        val catalog = tutorials.catalog.snapshot()
        request = service.readBackground({
            val refs = sources.values.map { it.recordId }.distinct()
                .flatMap(service.repository::graphMaterialReferences).groupBy({ it.graph }, { it.tutorial })
            if (refs.isEmpty()) return@readBackground emptyMap()
            val records = tutorials.store.list().associateBy { it.id }
            val entries = catalog.filter { it.tutorialId == null || it.tutorialId in records }
            val placed = entries.mapNotNullTo(hashSetOf()) { it.tutorialId }
            val items = entries + records.values.filterNot { it.id in placed }.map {
                com.lessplain.tutorial.catalog.CatalogItem("unfiled:${it.id}", null, it.title, it.id)
            }
            val cache = mutableMapOf<String, List<com.lessplain.tutorial.catalog.TutorialOutlineEntry>>()
            sources.mapNotNull { (node, source) ->
                val targets = refs[source] ?: return@mapNotNull null
                val rows = linkedRows(items, targets) { id ->
                    cache.getOrPut(id) {
                        tutorialOutline(records.getValue(id).markdown, tutorials.store.annotations(id))
                    }
                }
                if (rows.isEmpty()) null else node to rows
            }.toMap()
        }) { result ->
            if (!diagram.disposed && version == generation) {
                result.onSuccess { updated ->
                    val id = lessons.size?.node
                    val changed = id != null && outlines[id] != updated[id]
                    outlines = updated
                    lessons.linked = updated.keys
                    val restore = lessons.restore
                    lessons.restore = null
                    if (restore != null && restore.first in updated) {
                        val tree = LinkedOutline(updated.getValue(restore.first), restore.second)
                        lessons.display(restore.first, tree)
                        tree.selected?.let { progress[restore.first] = it }
                    } else if (changed) {
                        val rows = updated[id]
                        if (rows == null) collapse()
                        else {
                            val tree = LinkedOutline(rows, progress[id])
                            if (tree.selected == null) endSession()
                            lessons.display(id, tree)
                        }
                    }
                    diagram.repaint()
                }.onFailure { service.contentActions.notifyQuestionCopy("读取教程引用失败：${it.message}", true) }
            }
        }
    }

    private fun activate(hit: LessonHit) {
        val id = hit.node
        val row = hit.row
        if (row == null) {
            if (lessons.size?.node == id) return collapse()
            val rows = outlines[id] ?: return
            endSession()
            diagram.selectUnderstandingNode(id)
            if (diagram.zoom < 0.65) diagram.zoom = 1.0
            lessons.display(id, LinkedOutline(rows, progress[id]))
            return
        }
        val tree = lessons.outline ?: return
        if (row.point != null) read(id, row.point)
        else {
            tree.toggle(row)
            lessons.display(id, tree)
        }
    }

    private fun read(node: String, point: ReadingPoint) {
        if (session?.id != point.file) {
            endSession()
            session = TutorialReadingSession(tutorials, point.file, { step ->
                val tree = lessons.outline ?: return@TutorialReadingSession
                val current = ReadingPoint(point.file, step)
                progress[node] = current
                tree.select(current)
                lessons.display(node, tree)
            }, {
                session?.steps?.notice?.takeIf { it.isNotEmpty() }?.let { service.contentActions.notifyQuestionCopy(it, true) }
            }, diagram).also { it.steps.linkedNavigation = navigation }
        }
        session?.steps?.apply {
            select(point.step)
            if (!followSource && find(point.step) != null) locate()
        }
    }

    private val navigation = object : LinkedStepNavigation {
        private fun neighbor(delta: Int): ReadingPoint? {
            val active = session ?: return null
            val route = lessons.outline?.route ?: return null
            val index = route.indexOf(ReadingPoint(active.id, active.steps.stepId ?: return null))
            return if (index < 0) null else route.getOrNull(index + delta)
        }

        override fun available(delta: Int) = neighbor(delta) != null
        override fun move(delta: Int) {
            val target = neighbor(delta) ?: return
            val id = lessons.size?.node ?: return
            uiRead { tutorials.attempt { read(id, target) } }
        }
    }

    private fun endSession() {
        session?.close()
        session = null
    }

    fun collapse() {
        endSession()
        lessons.display(null, null)
    }

    override fun close() {
        version++
        refresh.stop()
        request?.close()
        edits.close()
        graphChanges.close()
        selection.close()
        lessons.dispose()
        endSession()
    }
}
