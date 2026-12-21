package com.lessplain.ide.canvas

import com.google.gson.Gson
import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.project.Project
import com.lessplain.core.graph.FollowUpLayer
import com.lessplain.ide.results.GraphAnswerResult
import com.lessplain.model.UnderstandingRecord
import com.lessplain.storage.UnderstandingRepository

/** 工具窗口图导航驻留于项目会话，持久化逻辑路由与运行中代次独立。 */
internal enum class PanelPage { HISTORY, CANVAS }

internal data class PanelCanvasRoute(val rootId: String, val layers: List<FollowUpLayer> = emptyList())
internal class PanelCanvasSession(private val read: () -> String?, private val write: (String?) -> Unit) {
    constructor(project: Project) : this(
        { PropertiesComponent.getInstance(project).getValue("Lessplain.Panel.LastCanvas") },
        { PropertiesComponent.getInstance(project).setValue("Lessplain.Panel.LastCanvas", it) },
    )
    var recordId: String? = null
    var rootRecordId: String? = null
    var layers: List<FollowUpLayer> = emptyList()
    var focusQuestionId: String? = null
    var answer: GraphAnswerResult? = null
    var previousLocation: PanelLocation? = null

    var navigationGeneration = 0L
        private set

    fun beginNavigation(): Long = ++navigationGeneration

    private val gson = Gson()
    fun load(): PanelCanvasRoute? = runCatching { read()?.let { gson.fromJson(it, PanelCanvasRoute::class.java) } }.getOrNull()
    fun remember(route: PanelCanvasRoute) { if (load() != route) write(gson.toJson(route)) }
    fun removeDeleted(ids: Set<String>) { load()?.takeIf { it.rootId in ids || it.layers.any { layer -> layer.recordId in ids } }?.let { write(null) } }
    fun clear() = write(null)
}

/** 只有已失效的导航目标可以静默丢弃。存储故障保留恢复位置，供下次重试。 */
internal class ExpiredCanvasRoute : IllegalArgumentException("上次画布已失效")

/** 在后台验证整条路由，不按失效的节点或列表下标猜测替代目标。 */
internal fun loadPanelCanvas(repository: UnderstandingRepository, route: PanelCanvasRoute): List<UnderstandingRecord> {
    fun lookup(id: String) = try {
        repository.getRecord(id)
    } catch (failure: com.lessplain.model.UnderstandingInputException) {
        if (repository.recordExists(id)) throw failure
        throw ExpiredCanvasRoute()
    }
    val root = lookup(route.rootId)
    if (root.parentId != null) throw ExpiredCanvasRoute()
    var parent = root.id
    return listOf(root) + route.layers.mapIndexed { index, layer ->
        val record = lookup(layer.recordId)
        val linked = if (index == 0) record.id == root.id else record.parentId == parent
        if (!linked || record.graph.nodes.none { it.id == layer.nodeId }) throw ExpiredCanvasRoute()
        parent = record.id
        record
    }
}

internal data class PanelLocation(
    val page: PanelPage,
    val recordId: String?,
    val nodeId: String?,
    val layers: List<FollowUpLayer>,
    val rootRecordId: String?,
    val focusQuestionId: String?,
)
