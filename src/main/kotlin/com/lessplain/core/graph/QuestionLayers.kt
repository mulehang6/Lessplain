package com.lessplain.core.graph

import com.lessplain.model.GraphEdge
import com.lessplain.model.GraphNode
import com.lessplain.model.UnderstandingGraph
import com.lessplain.model.UnderstandingRecord
import com.lessplain.model.graph.DiagramCluster
import com.lessplain.model.withMappedEvidence
import com.lessplain.storage.UnderstandingRepository

/** recordId 始终指向展示记录。旧路由有 nodeId，普通子图直接展示记录本身。 */
internal data class FollowUpLayer(
    val recordId: String,
    val nodeId: String?,
    val origin: com.lessplain.model.ExpansionRef? = null,
)

internal data class SourceNode(val record: UnderstandingRecord, val nodeId: String)

internal data class CanvasSourceEdge(val record: UnderstandingRecord, val edgeId: String)

/** 追问组的来源始终解析为真实子记录。 */
internal data class SourceCluster(val record: UnderstandingRecord)

internal data class QuestionCanvas(
    val record: UnderstandingRecord,
    val clusters: List<DiagramCluster>,
    val sources: Map<String, SourceNode>,
    val questionCounts: Map<String, Int>,
    val clusterSources: Map<String, SourceCluster> = emptyMap(),
    val edgeSources: Map<String, CanvasSourceEdge> = emptyMap(),
)

/** 使用每个回答的同一份快照构建分组、来源和节点。 */
internal fun buildQuestionCanvas(
    repository: UnderstandingRepository,
    owner: UnderstandingRecord,
    ownerNodeId: String,
): QuestionCanvas {
    val nodes = mutableListOf<GraphNode>()
    val edges = mutableListOf<GraphEdge>()
    val evidence = mutableListOf<com.lessplain.model.Evidence>()
    val clusters = mutableListOf<DiagramCluster>()
    val sources = linkedMapOf<String, SourceNode>()
    val counts = linkedMapOf<String, Int>()
    val clusterSources = linkedMapOf<String, SourceCluster>()
    val edgeSources = linkedMapOf<String, CanvasSourceEdge>()
    repository.questionsForRecord(owner.id).forEach { question ->
        if (repository.getContext(question.contextToken).nodeId != ownerNodeId) return@forEach
        val child = repository.recordForQuestion(question.id) ?: return@forEach
        val prefix = "q${question.id}_"
        run {
            child.graph.nodes.forEach { node ->
                val id = prefix + node.id
                nodes += node.withMappedEvidence(id) { prefix + it }
                sources[id] = SourceNode(child, node.id)
            }
            child.graph.edges.forEach { edge ->
                val canvasEdgeId = prefix + edge.id
                edges += edge.copy(id = canvasEdgeId, from = prefix + edge.from, to = prefix + edge.to,
                    evidenceIds = edge.evidenceIds.map { prefix + it })
                edgeSources[canvasEdgeId] = CanvasSourceEdge(child, edge.id)
            }
            child.graph.evidence.forEach { item -> evidence += item.copy(id = prefix + item.id) }
            repository.questionsForRecord(child.id).forEach { nested ->
                val target = repository.getContext(nested.contextToken).nodeId
                if (target != null) counts[prefix + target] = (counts[prefix + target] ?: 0) + 1
            }
            questionClusterMapping(question, child, prefix).forEach { (cluster, source) ->
                clusters += cluster
                clusterSources[cluster.id] = source
            }
        }
    }
    return QuestionCanvas(
        UnderstandingRecord("questions:${owner.id}:$ownerNodeId", owner.revision, owner.id, null,
            owner.graph.nodes.firstOrNull { it.id == ownerNodeId }?.label ?: "追问", "", null,
            UnderstandingGraph(nodes, edges, evidence), owner.createdAt),
        clusters, sources, counts, clusterSources, edgeSources,
    )
}
