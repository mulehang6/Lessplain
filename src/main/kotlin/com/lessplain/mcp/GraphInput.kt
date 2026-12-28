package com.lessplain.mcp

import com.lessplain.model.Evidence
import com.lessplain.model.GraphEdge
import com.lessplain.model.GraphNode
import com.lessplain.model.UnderstandingGraph
import kotlinx.serialization.Serializable

/** 工具使用平坦的图输入结构，避免 JSON 字符串及递归 schema。 */
@Serializable
data class NodeInput(
    val id: String,
    val label: String,
    val sourceId: String? = null,
    val kind: String = "step",
    val evidenceIds: List<String> = emptyList(),
    val flowRoles: List<String> = emptyList(),
    val endOutcome: String? = null,
    val citation: com.lessplain.model.GraphCitation? = null,
    val detailFiles: List<com.lessplain.model.DetailFile>? = null,
    val change: com.lessplain.model.NodeChange? = null,
)

@Serializable
data class EdgeInput(
    val id: String,
    val from: String,
    val to: String,
    val label: String = "",
    val relation: String = "control_flow",
    val condition: String? = null,
    val coverage: String? = null,
    val evidenceIds: List<String> = emptyList(),
    val inferred: Boolean? = null,
)

@Serializable
data class EvidenceInput(val id: String, val sourceId: String, val note: String? = null, val dependencySourceIds: List<String> = emptyList())

@Serializable
data class ClusterInput @JvmOverloads constructor(val id: String, val label: String, val nodeIds: List<String>, val parents: List<String>? = null)

@Serializable
data class GraphInput(
    val nodes: List<NodeInput>,
    val edges: List<EdgeInput>,
    val evidence: List<EvidenceInput> = emptyList(),
    val clusters: List<ClusterInput> = emptyList(),
)

@Serializable
data class FrozenSource(
    val id: String,
    val path: String,
    val context: String,
    val focus: String,
    val start: Int,
    val end: Int,
    val version: String,
)

@Serializable
data class FrozenContext(
    val id: String,
    val question: String,
    val sourceIds: List<String>,
    val graphContextToken: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val detail: com.lessplain.model.DetailContext? = null,
)

/** 可恢复的输入错误包含字段位置，版本冲突附带当前版本。 */
class GraphInputProblem(val code: String, val field: String, message: String, val currentRevision: Int? = null) : IllegalArgumentException(message)

internal fun requireInputField(condition: Boolean, code: String, field: String, message: String) {
    if (!condition) throw GraphInputProblem(code, field, message)
}

/** 结构化工具及两种画布宿主共享图模型，源码引用先由插件解析。 */
internal fun GraphInput.toUnderstanding(source: (String) -> com.lessplain.model.SourceAnchor = { error("未提供源码解析器：$it") }): UnderstandingGraph = UnderstandingGraph(
    nodes = nodes.mapIndexed { index, node ->
        val field = "graph.nodes[$index]"
        if (node.kind == "concept") {
            fun check(empty: Boolean, name: String) = requireInputField(empty, "INVALID_INPUT", "$field.$name",
                "概念节点不支持 $name，请将源码放在独立源码节点或下层")
            check(node.sourceId == null, "sourceId")
            check(node.evidenceIds.isEmpty(), "evidenceIds")
            check(node.citation == null, "citation")
            check(node.detailFiles.isNullOrEmpty(), "detailFiles")
        } else if (node.kind != "placeholder") {
            requireInputField(node.sourceId != null || node.evidenceIds.isNotEmpty(), "INVALID_INPUT",
                "$field.sourceId", "节点 ${node.id} 缺少可定位的锚点或证据")
        }
        GraphNode(node.id, node.label, node.kind, node.sourceId?.let(source), node.evidenceIds,
            node.flowRoles, node.endOutcome, node.citation, node.detailFiles, node.change)
    },
    edges = edges.map { GraphEdge(it.id, it.from, it.to, it.relation, it.condition, it.coverage, it.evidenceIds, it.inferred, it.label.ifBlank { null }) },
    evidence = evidence.map { Evidence(it.id, source(it.sourceId), it.note, it.dependencySourceIds.map(source)) },
    clusters = clusters.map { com.lessplain.model.graph.GraphCluster(it.id, it.label, it.nodeIds, it.parents) },
)
