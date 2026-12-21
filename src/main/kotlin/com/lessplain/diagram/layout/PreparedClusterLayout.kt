package com.lessplain.diagram.layout

import com.lessplain.diagram.geometry.DiagramTextMetrics
import com.lessplain.diagram.geometry.LayoutDirection
import com.lessplain.diagram.geometry.UnderstandingGraphLayout
import com.lessplain.ide.canvas.GraphLayoutPreference
import com.lessplain.model.DiagramCluster
import com.lessplain.model.UnderstandingRecord
import java.awt.Font
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.atomic.AtomicReference

/** 历史页和真实画布共用同一方向规则。窗口在打开前改变大小时，以真实宽度为准。 */
internal fun GraphLayoutPreference.directionFor(width: Int): LayoutDirection = when (this) {
    GraphLayoutPreference.VERTICAL -> LayoutDirection.VERTICAL
    GraphLayoutPreference.HORIZONTAL -> LayoutDirection.HORIZONTAL
    GraphLayoutPreference.AUTO -> if (width < 800) LayoutDirection.VERTICAL else LayoutDirection.HORIZONTAL
}

internal fun UnderstandingRecord.rootClusters(): List<DiagramCluster> =
    if (parentId != null) emptyList() else graph.clusters.map {
        DiagramCluster(it.id, (it.parents.orEmpty() + it.title).joinToString("  ›  "), it.nodeIds.toSet())
    }

/**
 * 每个项目只保留最近一张分组图的初始布局。后台、工具窗口和编辑器共用一个只读结果，
 * 先打开时不用等预排任务出队。折叠、细讲和拖动都生成画布私有的新布局。
 */
internal class PreparedClusterLayout(
    private val font: () -> Font = DiagramTextMetrics::font,
    private val compute: (UnderstandingRecord, LayoutDirection) -> UnderstandingGraphLayout = { record, direction ->
        layoutUnderstandingClusters(record.graph, record.rootClusters(), direction)
    },
) {
    private class Ticket(
        val record: UnderstandingRecord,
        val direction: LayoutDirection,
        val task: FutureTask<Pair<Font, UnderstandingGraphLayout>>,
    )

    private val next = AtomicReference<Ticket?>()

    /** 只登记任务，调用方在项目后台执行返回的函数。新请求取代尚未启动的旧请求。 */
    fun offer(record: UnderstandingRecord, direction: LayoutDirection): (() -> Unit)? {
        if (record.parentId != null || record.graph.clusters.isEmpty()) return null
        val ticket = Ticket(record, direction, FutureTask { font() to compute(record, direction).prepareForDisplay() })
        while (true) {
            val old = next.get()
            if (old?.record?.id == record.id && old.record.revision == record.revision &&
                old.direction == direction) return null
            if (next.compareAndSet(old, ticket)) break
        }
        return { if (next.get() === ticket) ticket.task.run() }
    }

    /** 仅在画布布局线程调用。未命中、字体变化或准备失败时由画布走常规排版。 */
    fun lookup(record: UnderstandingRecord, direction: LayoutDirection): UnderstandingGraphLayout? {
        val ticket = next.get() ?: return null
        if (ticket.direction != direction || ticket.record.id != record.id ||
            ticket.record.revision != record.revision || ticket.record.graph != record.graph) return null
        ticket.task.run()
        val (measured, layout) = try {
            ticket.task.get()
        } catch (failure: ExecutionException) {
            next.compareAndSet(ticket, null)
            val cause = failure.cause
            if (cause is Error) throw cause
            if (cause is java.util.concurrent.CancellationException) throw cause
            return null
        }
        if (measured == font()) return layout
        next.compareAndSet(ticket, null)
        return null
    }

    fun clear(deleted: Set<String>? = null) {
        next.updateAndGet { it?.takeUnless { ticket -> deleted == null || ticket.record.id in deleted } }
    }
}
