package com.lessplain.explore

import com.google.gson.Gson
import com.lessplain.model.UnderstandingRecord
import com.lessplain.model.sourceAnchor
import java.util.Base64

/** 观测点与展示节点分开保存，重复事件不得按 nodeId 覆盖。 */
internal data class Probe(val node: String, val path: String, val line: Int, val version: String)
internal data class TraceEvent(val seq: Int, val at: Probe, val values: Map<String, String>)
internal data class RunLog(
    val record: String,
    val revision: Int,
    val events: List<TraceEvent>,
    val status: String,
    val runId: String? = null,
    val entry: String? = null,
) {
    fun counts() = events.groupingBy { it.at.node }.eachCount()

    /** 相邻观测只能高亮唯一的直接边，禁止沿静态图自动补齐中间路径。 */
    fun edgeAt(graph: UnderstandingRecord, index: Int): Set<String> {
        val before = events.getOrNull(index - 1)?.at?.node ?: return emptySet()
        val current = events.getOrNull(index)?.at?.node ?: return emptySet()
        val edge = graph.graph.edges.singleOrNull {
            it.from == before && it.to == current && it.relation in setOf("control_flow", "call")
        } ?: return emptySet()
        return setOf(edge.id)
    }
}

internal fun UnderstandingRecord.probes(): List<Probe> = graph.nodes.mapNotNull { n ->
    val source = graph.sourceAnchor(n) ?: return@mapNotNull null
    val line = source.lineHint ?: return@mapNotNull null
    if (!source.path.endsWith(".py")) return@mapNotNull null
    Probe(n.id, source.path, line + source.text.take(source.focusStart ?: 0).count { it == '\n' },
        source.version.removePrefix("sha256:"))
}

internal fun UnderstandingRecord.recorder(): String {
    val probes = probes()
    require(probes.isNotEmpty()) { "此图没有可执行的 Python 源码行" }
    require(probes.distinctBy { it.path to it.line }.size == probes.size) { "同一行对应多个节点，请先消歧" }
    val plan = Gson().toJson(mapOf("record" to id, "revision" to revision, "probes" to probes))
    val template = requireNotNull(RunLog::class.java.getResourceAsStream("/lessplain_trace.py"))
    return template.bufferedReader().use { it.readText() }.replace("__PLAN__", Base64.getEncoder().encodeToString(plan.toByteArray()))
}

internal fun UnderstandingRecord.parseRun(json: String): RunLog {
    require(json.length <= 8_000_000) { "运行记录过大，请缩小观测范围" }
    val log = Gson().fromJson(json, RunLog::class.java)
    require(log.record == id && log.revision == revision) { "运行对应另一张图或版本" }
    val plan = probes().toSet()
    require(log.status in setOf("complete", "exception", "truncated")) { "运行状态无效" }
    require(log.events.size in 1..10000) { "没有命中可回放的节点，或超出事件上限" }
    log.events.forEachIndexed { index, event ->
        require(event.seq == index + 1 && event.at in plan) { "事件 ${index + 1} 的顺序、位置或版本不匹配" }
        require(event.values.size <= 16 && event.values.all { it.key.length <= 64 && it.value.length <= 160 })
    }
    return log
}
