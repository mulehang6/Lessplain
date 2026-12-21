package com.lessplain.core

import com.lessplain.model.GraphEdge
import com.lessplain.model.RouteNavigationState
import com.lessplain.model.UnderstandingGraph

/** 阅读路线由待确定的上游前缀和已选择的后缀组成，不代表运行事实。 */
class StaticExplorer(
    private val graph: UnderstandingGraph,
    savedEdges: List<String> = emptyList(),
    savedNodeId: String? = null,
    savedNavigationState: RouteNavigationState? = null,
    scopes: Map<String, String> = emptyMap(),
) {
    val routeScopes: Map<String, String> = scopes.toMap()
    private val routeGraph = RouteGraph(graph, routeScopes)
    private val nodeIds = routeGraph.nodeIds
    private val resolver = IncomingRouteResolver(routeGraph)
    private val remembered = mutableMapOf<String, String>()
    private var explicitStart = false
    private var filling: IncomingRouteResolver.Fill? = null
    var routeNotice: String? = null
        private set
    private val edgesById = routeGraph.edges.associateBy { it.id }
    private val upstream = UpstreamPathResolver(routeGraph)
    private val selectedEdges = mutableListOf<String>()
    private var startNodeId = defaultStartNodeId()
    private val visits = hashMapOf<String, Int>()

    /** staticPath 仅暴露有序且由用户明确选择的后缀。 */
    val path: List<String> get() = selectedEdges.toList()
    val currentNodeId: String
        get() = selectedEdges.lastOrNull()?.let { edgesById[it]?.to } ?: startNodeId
    val navigationState: RouteNavigationState get() = RouteNavigationState(startNodeId, path)
    val highlightedEdgeIds: Set<String> get() = upstream.edgeIdsTo(startNodeId) + selectedEdges
    val canPrevious: Boolean get() = availableEdges(StepDirection.PREVIOUS).isNotEmpty()
    val canNext: Boolean get() = availableEdges().any(::canAppend)
    val isChoosingIncoming: Boolean get() = filling != null
    val canComplete: Boolean get() = availableEdges(StepDirection.PREVIOUS).isNotEmpty()

    init {
        restorePath(savedEdges, savedNodeId, savedNavigationState)
    }

    fun availableEdges(direction: StepDirection = StepDirection.NEXT): List<GraphEdge> =
        (if (direction == StepDirection.NEXT) routeGraph.outgoing else routeGraph.incoming)
            .get(currentNodeId).orEmpty().filter { it.from != it.to }

    /** 聚焦新节点展开其上游；再次点击当前节点保留已选择路线。 */
    fun jumpTo(nodeId: String): Boolean {
        if (nodeId !in nodeIds) return false
        if (nodeId == currentNodeId) return true
        cancelIncoming()
        routeNotice = null
        resetPath(nodeId)
        explicitStart = true
        return true
    }

    /** 同步源码或捕获上下文时保留最近一次选中的访问位置。 */
    fun synchronizeNode(nodeId: String): Boolean {
        if (nodeId !in nodeIds) return false
        if (nodeId == currentNodeId) return true
        return truncateToVisit(nodeId) || jumpTo(nodeId)
    }

    /** 快照无效时保留选中节点，并展开其上游路线。 */
    fun restorePath(
        savedEdges: List<String>,
        savedNodeId: String?,
        savedNavigationState: RouteNavigationState? = null,
    ): Boolean {
        cancelIncoming()
        routeNotice = null
        val nodeId = savedNodeId?.takeIf { it in nodeIds }
        resetPath(nodeId ?: defaultStartNodeId())
        if (nodeId == null) return savedEdges.isEmpty() && savedNavigationState == null
        val candidate = savedNavigationState?.selectedEdgeIds ?: savedEdges
        val restored = validateSavedPath(candidate, nodeId) ?: return false
        if (savedNavigationState != null && savedNavigationState.prefixNodeId != restored.first) return false
        resetPath(restored.first)
        for (id in restored.second) {
            val edge = edgesById.getValue(id)
            appendEdge(edge)
            remembered[edge.to] = id
        }
        return true
    }

    fun next(): StepResult = step(StepDirection.NEXT)

    fun previous(): StepResult = step(StepDirection.PREVIOUS)

    private fun step(direction: StepDirection): StepResult {
        if (isChoosingIncoming) return StepResult.InvalidChoice
        val edges = availableEdges(direction)
        if (direction == StepDirection.NEXT && edges.isNotEmpty() && edges.none(::canAppend)) return StepResult.Limit
        return when (edges.size) {
            0 -> StepResult.End
            1 -> choose(edges.single().id, direction)
            else -> StepResult.Choose(edges)
        }
    }

    fun choose(edgeId: String, direction: StepDirection = StepDirection.NEXT): StepResult {
        val edge = availableEdges(direction).firstOrNull { it.id == edgeId } ?: return StepResult.InvalidChoice
        if (direction == StepDirection.NEXT) {
            if (!canAppend(edge)) return StepResult.Limit
            appendEdge(edge)
        } else if (!truncateToVisit(edge.from)) {
            jumpTo(edge.from)
        }
        remembered[edge.to] = edge.id
        explicitStart = true
        return StepResult.Moved(currentNodeId)
    }

    private fun truncateToVisit(nodeId: String): Boolean {
        // 排除末尾访问位置，使循环中的后退只移除一次出现。
        for (index in selectedEdges.indices.reversed()) {
            if (edgesById.getValue(selectedEdges[index]).from == nodeId) {
                while (selectedEdges.size > index) {
                    val target = edgesById.getValue(selectedEdges.removeLast()).to
                    val count = visits.getValue(target)
                    if (count == 1) visits.remove(target) else visits[target] = count - 1
                }
                return true
            }
        }
        return false
    }

    private fun defaultStartNodeId(): String = graph.nodes.firstOrNull { it.id in nodeIds && "start" in it.flowRoles }?.id
        ?: graph.nodes.firstOrNull { node -> node.id in nodeIds && node.id !in routeGraph.incoming }?.id
        ?: graph.nodes.firstOrNull { it.id in nodeIds }?.id.orEmpty()

    private fun validateSavedPath(savedEdges: List<String>, savedNodeId: String): Pair<String, List<String>>? {
        if (savedEdges.size > graph.nodes.size + MAX_REPEATED_VISITS) return null
        if (savedEdges.isEmpty()) return savedNodeId to emptyList()
        var first: GraphEdge? = null
        var previous: GraphEdge? = null
        for (edgeId in savedEdges) {
            val edge = edgesById[edgeId] ?: return null
            if (previous != null && previous.to != edge.from) return null
            if (first == null) first = edge
            previous = edge
        }
        if (previous?.to != savedNodeId) return null
        val start = requireNotNull(first).from
        if (repeatedVisits(start, savedEdges) > MAX_REPEATED_VISITS) return null
        return start to savedEdges.toList()
    }

    /** 显式补全选定路线；临时选择不改变普通的逐步阅读。 */
    fun completeRoute(reselect: Boolean = true): StepResult {
        cancelIncoming()
        val fill = resolver.begin(currentNodeId, if (reselect) emptyMap() else remembered,
            fixedSuffix = if (reselect) emptyList() else path,
            knownStart = startNodeId.takeIf { !reselect && (explicitStart || path.isNotEmpty()) }).advance()
        filling = fill
        return fillResult(fill)
    }

    /** 点击当前节点入边后固定第一段，再逐处分叉选择上游，始终保留目标焦点。 */
    fun completeViaIncoming(edgeId: String): StepResult {
        val edge = availableEdges(StepDirection.PREVIOUS).firstOrNull { it.id == edgeId }
            ?: return StepResult.InvalidChoice
        cancelIncoming()
        val fill = resolver.begin(currentNodeId, emptyMap(), fixedSuffix = listOf(edge.id),
            knownStart = edge.from).advance()
        filling = fill
        return fillResult(fill)
    }

    fun chooseIncoming(edgeId: String): StepResult {
        val fill = filling ?: return choose(edgeId, StepDirection.PREVIOUS)
        if (!fill.choose(edgeId)) return StepResult.InvalidChoice
        return fillResult(fill)
    }

    fun cancelIncoming() {
        filling = null
    }

    private fun fillResult(fill: IncomingRouteResolver.Fill): StepResult {
        if (fill.choices.isNotEmpty()) return StepResult.Choose(fill.choices)
        filling = null
        if (fill.complete) {
            remembered.putAll(fill.confirmed)
            applyFill(fill)
            return StepResult.Moved(currentNodeId)
        }
        routeNotice = fill.reason
        return StepResult.Limit
    }

    private fun applyFill(fill: IncomingRouteResolver.Fill) {
        restorePath(fill.path, fill.target)
        routeNotice = fill.reason
    }

    private fun resetPath(start: String) {
        startNodeId = start
        selectedEdges.clear()
        visits.clear()
        visits[start] = 1
    }

    private fun appendEdge(edge: GraphEdge) {
        selectedEdges += edge.id
        visits[edge.to] = (visits[edge.to] ?: 0) + 1
    }

    /** 重复次数等于访问总数减去不同节点数。候选很多时无需逐条重扫后缀。 */
    private fun canAppend(edge: GraphEdge): Boolean =
        edge.to !in visits || selectedEdges.size + 1 - visits.size < MAX_REPEATED_VISITS

    private fun repeatedVisits(start: String, edgeIds: List<String>): Int {
        val visited = mutableSetOf(start)
        return edgeIds.count { !visited.add(requireNotNull(edgesById[it]).to) }
    }

    private companion object {
        const val MAX_REPEATED_VISITS = 100
    }
}

/** 相对于当前节点的方向，不受访问历史影响。 */
enum class StepDirection { PREVIOUS, NEXT }

sealed interface StepResult {
    data class Moved(val nodeId: String) : StepResult
    data class Choose(val edges: List<GraphEdge>) : StepResult
    data object End : StepResult
    data object Limit : StepResult
    data object InvalidChoice : StepResult
}
