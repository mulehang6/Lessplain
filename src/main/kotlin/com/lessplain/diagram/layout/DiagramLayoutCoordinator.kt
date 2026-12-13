package com.lessplain.diagram.layout

import com.lessplain.diagram.geometry.LayoutDirection
import com.lessplain.diagram.geometry.UnderstandingGraphLayout
import java.util.EnumMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import javax.swing.SwingUtilities

/** 同一时间只执行一次布局，仅保留最新请求。 */
internal class DiagramLayoutCoordinator(
    private val compute: (LayoutDirection) -> UnderstandingGraphLayout,
    private val onResult: (LayoutDirection, Result<UnderstandingGraphLayout>) -> Unit,
) : AutoCloseable {
    private data class Request(val version: Long, val direction: LayoutDirection, val generation: Long)
    // 空闲画布不常驻工作线程，关闭时仍能中断本画布正在进行的计算。
    private val executor = ThreadPoolExecutor(0, 1, 15L, TimeUnit.SECONDS, LinkedBlockingQueue()) { task ->
        Thread(task, "understanding-elk-layout").apply { isDaemon = true }
    }
    private var version = 0L
    private var running = false
    private var pending: Request? = null
    private var closed = false
    private var generation = 0L
    private val geometryCache = EnumMap<LayoutDirection, UnderstandingGraphLayout>(LayoutDirection::class.java)
    val busy: Boolean get() = running || pending != null

    fun request(direction: LayoutDirection) {
        if (closed) return
        pending = Request(++version, direction, generation)
        if (!running) startNext()
    }

    /** 字体或测量规则变化后，旧任务写回的缓存也不能被新一代请求复用。 */
    fun invalidateMeasurements() {
        generation++
        geometryCache.clear()
    }

    private fun startNext() {
        val request = pending ?: return
        pending = null
        running = true
        // 缓存只在 EDT 访问。过时或已关闭的工作线程不能把旧几何写回。
        val cached = geometryCache[request.direction]
        executor.execute {
            val result = runCatching { cached ?: compute(request.direction) }
            SwingUtilities.invokeLater {
                running = false
                if (!closed && request.generation == generation) {
                    result.onSuccess { geometryCache[request.direction] = it }
                    if (request.version == version) onResult(request.direction, result)
                }
                if (!closed) startNext()
            }
        }
    }

    override fun close() {
        closed = true
        version++
        pending = null
        geometryCache.clear()
        executor.shutdownNow()
    }
}
