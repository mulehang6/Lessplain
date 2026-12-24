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
    val path = mutableListOf(root)
    var owner = root
    var questionNode: String? = null
    for (layer in route.layers) {
        val parentId = layer.origin?.recordId ?: layer.recordId
        val parent = if (questionNode == null) {
            if (parentId != owner.id) throw ExpiredCanvasRoute()
            owner
        } else {
            val answer = lookup(parentId)
            if (answer.parentId != owner.id || answer.questionId == null ||
                answer.contextToken?.let { repository.getContext(it).nodeId } != questionNode) throw ExpiredCanvasRoute()
            answer
        }
        questionNode = layer.nodeId
        owner = if (layer.origin != null) {
            val child = lookup(layer.recordId)
            val origin = layer.origin
            val exists = when (origin.kind) {
                "node" -> parent.graph.nodes.any { it.id == origin.id }
                "edge" -> parent.graph.edges.any { it.id == origin.id }
                else -> false
            }
            if (!exists || questionNode != null || child.expandFrom != origin || child.parentId != parent.id ||
                parent.revision < origin.revision) throw ExpiredCanvasRoute()
            child
        } else {
            if (parent.graph.nodes.none { it.id == questionNode }) throw ExpiredCanvasRoute()
            parent
        }
        path += owner
    }
    return path
}

/** 只对失效的链接逐级回退。数据库故障交由原有错误处理流程报告。 */
internal fun recoverPanelCanvas(repository: UnderstandingRepository, route: PanelCanvasRoute): List<UnderstandingRecord> {
    var current = route
    while (true) {
        try {
            return loadPanelCanvas(repository, current)
        } catch (expired: ExpiredCanvasRoute) {
            if (current.layers.isEmpty()) throw expired
            current = current.copy(layers = current.layers.dropLast(1))
        }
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
