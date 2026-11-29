package com.lessplain.ui

import com.lessplain.diagram.DiagramCluster
import com.lessplain.ide.UnderstandingService
import com.lessplain.model.GraphNode
import com.lessplain.model.GraphEdge
import com.lessplain.model.UnderstandingGraph
import com.lessplain.model.UnderstandingQuestion
import com.lessplain.model.UnderstandingRecord

internal data class FollowUpLayer(val recordId: String, val nodeId: String)

internal data class SourceNode(val record: UnderstandingRecord, val nodeId: String)

internal data class CanvasSourceEdge(val record: UnderstandingRecord, val edgeId: String)

internal data class QuestionCanvas(
    val record: UnderstandingRecord,
    val clusters: List<DiagramCluster>,
    val sources: Map<String, SourceNode>,
    val questionCounts: Map<String, Int>,
    val clusterSources: Map<String, SourceCluster> = emptyMap(),
    val edgeSources: Map<String, CanvasSourceEdge> = emptyMap(),
)

internal fun questionsForNode(
    service: UnderstandingService, record: UnderstandingRecord, nodeId: String,
): List<UnderstandingQuestion> = service.repository.questionsForRecord(record.id).filter { question ->
    service.repository.getContext(question.contextToken).nodeId == nodeId &&
        service.repository.recordForQuestion(question.id) != null
}
internal fun buildQuestionCanvas(
    service: UnderstandingService,
    owner: UnderstandingRecord,
    ownerNodeId: String,
    questions: List<UnderstandingQuestion>,
    revision: Int,
): QuestionCanvas {
    val nodes = mutableListOf<GraphNode>()
    val edges = mutableListOf<GraphEdge>()
    val evidence = mutableListOf<com.lessplain.model.Evidence>()
    val clusters = mutableListOf<DiagramCluster>()
    val sources = linkedMapOf<String, SourceNode>()
    val counts = linkedMapOf<String, Int>()
    val clusterSources = linkedMapOf<String, SourceCluster>()
    val edgeSources = linkedMapOf<String, CanvasSourceEdge>()
    questions.forEach { question ->
        val child = service.repository.recordForQuestion(question.id)
        if (child == null) return@forEach
        val prefix = "q${question.id}_"
        run {
            child.graph.nodes.forEach { node ->
                val id = prefix + node.id
                nodes += node.copy(id = id, evidenceIds = node.evidenceIds.map { prefix + it })
                sources[id] = SourceNode(child, node.id)
            }
            child.graph.edges.forEach { edge ->
                val canvasEdgeId = prefix + edge.id
                edges += edge.copy(id = canvasEdgeId, from = prefix + edge.from, to = prefix + edge.to,
                    evidenceIds = edge.evidenceIds.map { prefix + it })
                edgeSources[canvasEdgeId] = CanvasSourceEdge(child, edge.id)
            }
            child.graph.evidence.forEach { item -> evidence += item.copy(id = prefix + item.id) }
            service.repository.questionsForRecord(child.id).forEach { nested ->
                val target = service.repository.getContext(nested.contextToken).nodeId
                if (target != null) counts[prefix + target] = (counts[prefix + target] ?: 0) + 1
            }
            questionClusterMapping(question, child, prefix).forEach { (cluster, source) ->
                clusters += cluster
                clusterSources[cluster.id] = source
            }
        }
    }
    return QuestionCanvas(
        UnderstandingRecord("questions:${owner.id}:$ownerNodeId", revision, owner.id, null,
            owner.graph.nodes.firstOrNull { it.id == ownerNodeId }?.label ?: "追问", "", null,
            UnderstandingGraph(nodes, edges, evidence), owner.createdAt),
        clusters, sources, counts, clusterSources, edgeSources,
    )
}
