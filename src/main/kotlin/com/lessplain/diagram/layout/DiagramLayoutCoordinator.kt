package com.lessplain.diagram.layout

import com.lessplain.diagram.detail.DetailSize
import com.lessplain.diagram.geometry.LayoutDirection
import com.lessplain.diagram.geometry.UnderstandingGraphLayout
import com.lessplain.model.DiagramCluster
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import javax.swing.SwingUtilities

/** 在 EDT 捕获一次，后台排版与缓存都使用同一份视图状态。 */
internal data class LayoutView(
    val direction: LayoutDirection,
    val groups: List<DiagramCluster>? = null,
    val expansion: DetailSize? = null,
    val folded: Set<String> = emptySet(),
)

/** 同一时间只执行一次布局，仅保留最新请求。 */
internal class DiagramLayoutCoordinator(
    private val compute: (LayoutView) -> UnderstandingGraphLayout,
    private val onResult: (LayoutDirection, Result<UnderstandingGraphLayout>) -> Unit,
) : AutoCloseable {
    private data class Request(val version: Long, val view: LayoutView, val generation: Long)
    // 空闲画布不常驻工作线程，关闭时仍能中断本画布正在进行的计算。
    private val executor = ThreadPoolExecutor(0, 1, 15L, TimeUnit.SECONDS, LinkedBlockingQueue()) { task ->
        Thread(task, "understanding-elk-layout").apply { isDaemon = true }
    }
    private var version = 0L
    private var running = false
    private var pending: Request? = null
    private var closed = false
    private var generation = 0L
    // 只保留最近四个视图，关闭细讲、撤销折叠及切换方向时可直接复用。
    private val geometryCache = object : LinkedHashMap<LayoutView, UnderstandingGraphLayout>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<LayoutView, UnderstandingGraphLayout>?) = size > 4
    }
    val busy: Boolean get() = running || pending != null

    fun request(view: LayoutView) {
        if (closed) return
        pending = Request(++version, view, generation)
        if (!running) startNext()
    }

    /** 手动位置也串行使用画布线程，由调用方合并请求并校验预览身份。 */
    fun dispatchPlacement(
        compute: () -> UnderstandingGraphLayout,
        deliver: (Result<UnderstandingGraphLayout>) -> Unit,
    ): AutoCloseable {
        val task = executor.submit {
            val result = runCatching { compute().prepareForDisplay() }
            SwingUtilities.invokeLater { if (!closed) deliver(result) }
        }
        return AutoCloseable { task.cancel(true) }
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
        val cached = geometryCache[request.view]
        if (cached != null) {
            SwingUtilities.invokeLater { deliver(request, Result.success(cached)) }
            return
        }
        executor.execute {
            val result = runCatching {
                compute(request.view).prepareForDisplay()
            }
            SwingUtilities.invokeLater { deliver(request, result) }
        }
    }

    private fun deliver(request: Request, result: Result<UnderstandingGraphLayout>) {
        running = false
        if (closed) return
        if (request.generation == generation) {
            result.onSuccess { geometryCache[request.view] = it }
            if (request.version == version) onResult(request.view.direction, result)
        }
        if (!running) startNext()
    }

    override fun close() {
        closed = true
        version++
        pending = null
        geometryCache.clear()
        executor.shutdownNow()
    }
}

/** 交叉点与跨组关系的计算不能推迟到第一次绘制。 */
internal fun UnderstandingGraphLayout.prepareForDisplay() = apply {
    crossings
    connections
    edgesById
}
