package com.lessplain.diagram.layout.cache

import com.lessplain.diagram.geometry.DiagramTextMetrics
import com.lessplain.diagram.geometry.LayoutDirection
import com.lessplain.diagram.geometry.UnderstandingGraphLayout
import com.lessplain.diagram.layout.layoutUnderstandingClusters
import com.lessplain.diagram.layout.layoutUnderstandingGraph
import com.lessplain.diagram.layout.prepareForDisplay
import com.lessplain.ide.canvas.GraphLayoutPreference
import com.lessplain.model.UnderstandingRecord
import com.lessplain.model.graph.DiagramCluster
import java.awt.Font
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask

/** 历史页和真实画布共用同一方向规则。窗口在打开前改变大小时，以真实宽度为准。 */
internal fun GraphLayoutPreference.directionFor(width: Int): LayoutDirection = when (this) {
    GraphLayoutPreference.VERTICAL -> LayoutDirection.VERTICAL
    GraphLayoutPreference.HORIZONTAL -> LayoutDirection.HORIZONTAL
    GraphLayoutPreference.AUTO -> if (width < 800) LayoutDirection.VERTICAL else LayoutDirection.HORIZONTAL
}

internal fun UnderstandingRecord.rootClusters(): List<DiagramCluster> =
    if (parentId != null && expandFrom == null) emptyList() else graph.clusters.map {
        DiagramCluster(it.id, (it.parents.orEmpty() + it.title).joinToString("  ›  "), it.nodeIds.toSet())
    }

/** 无分组的根图与追问图沿用独立图布局，避免人为添加分组。 */
internal fun UnderstandingRecord.initialLayout(direction: LayoutDirection): UnderstandingGraphLayout {
    val groups = rootClusters()
    return if (groups.isEmpty()) layoutUnderstandingGraph(graph, direction)
    else layoutUnderstandingClusters(graph, groups, direction)
}

/**
 * 项目内共用最近四份只读初始布局。后台预排只允许一个尚未启动的任务，
 * 工具窗口和编辑器可直接接管该任务。折叠、细讲及手动位置仍归各画布。
 */
internal class PreparedClusterLayout(
    private val font: () -> Font = DiagramTextMetrics::font,
    private val compute: (UnderstandingRecord, LayoutDirection) -> UnderstandingGraphLayout = UnderstandingRecord::initialLayout,
) {
    private data class Key(val id: String, val revision: Int, val direction: LayoutDirection)
    private class Ticket(
        val record: UnderstandingRecord,
        val task: FutureTask<Pair<Font, UnderstandingGraphLayout>>,
        val background: Boolean,
    )
    private val recent = LinkedHashMap<Key, Ticket>(8, 0.75f, true)
    private var pending: Key? = null

    private fun add(key: Key, record: UnderstandingRecord, background: Boolean): Ticket {
        val task = FutureTask { font() to compute(record, key.direction).prepareForDisplay() }
        val ticket = Ticket(record, task, background)
        recent[key] = ticket
        if (recent.size > 4) recent.remove(recent.keys.first())
        return ticket
    }

    /** 只登记，EDT 不比较图或进行文件操作。 */
    @Synchronized
    fun offer(record: UnderstandingRecord, direction: LayoutDirection): (() -> Unit)? {
        if (record.parentId != null || record.graph.clusters.isEmpty()) return null
        val key = Key(record.id, record.revision, direction)
        if (recent.containsKey(key)) return null
        pending?.let { recent.remove(it) }
        val ticket = add(key, record, background = true)
        pending = key
        return {
            val start = synchronized(this) {
                if (pending == key && recent[key] === ticket) {
                    pending = null
                    true
                } else false
            }
            if (start) ticket.task.run()
        }
    }

    /** 仅供布局线程调用。等待 Future 时不持有项目锁，允许不同图并行排版。 */
    fun lookup(record: UnderstandingRecord, direction: LayoutDirection, create: Boolean = false): UnderstandingGraphLayout? {
        val key = Key(record.id, record.revision, direction)
        val ticket = synchronized(this) {
            if (pending == key) pending = null
            recent[key] ?: if (create) add(key, record, background = false) else return null
        }
        if (ticket.record.graph != record.graph || ticket.record.parentId != record.parentId) {
            if (create) synchronized(this) { recent.remove(key, ticket) }
            return null
        }
        ticket.task.run()
        val (measured, layout) = try {
            ticket.task.get()
        } catch (failure: ExecutionException) {
            synchronized(this) { recent.remove(key, ticket) }
            val cause = failure.cause
            if (cause is Error) throw cause
            if (cause is java.util.concurrent.CancellationException) throw cause
            if (!ticket.background) throw cause ?: failure
            return null
        }
        if (measured == font()) return layout
        synchronized(this) { recent.remove(key, ticket) }
        return null
    }

    @Synchronized
    fun clear(deleted: Set<String>? = null) {
        recent.keys.removeIf { deleted == null || it.id in deleted }
        pending = pending?.takeIf { it in recent }
    }
}
