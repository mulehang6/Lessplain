package com.lessplain.model

import com.lessplain.model.graph.sourceAnchor
import kotlinx.serialization.Serializable

/** 一个节点可挂多篇讲解。文件只负责组织内容，与源码所在的物理文件无关。 */
@Serializable
data class DetailFile(val id: String, val title: String, val steps: List<DetailStep>)

/** 同一片段可以从不同角度讲多次。未指定证据的条目沿用原节点的主定位。 */
@Serializable
data class DetailStep(val id: String, val title: String, val body: String, val evidenceId: String? = null)

internal fun GraphNode.validateDetailFiles() {
    val files = detailFiles.orEmpty()
    val fileIds = hashSetOf<String>()
    for (file in files) {
        requireInput(kind != "placeholder", "占位节点不能挂讲解文件")
        requireInput(file.id.isNotBlank() && fileIds.add(file.id), "节点 $id 讲解文件 ID 为空或重复")
        requireInput(file.title.isNotBlank() && file.steps.isNotEmpty(), "讲解文件 ${file.id} 缺少标题或条目")
        val stepIds = hashSetOf<String>()
        for (step in file.steps) {
            requireInput(step.id.isNotBlank() && stepIds.add(step.id), "讲解文件 ${file.id} 条目 ID 为空或重复")
            requireInput(step.title.isNotBlank() && step.body.isNotBlank(), "条目 ${step.id} 缺少标题或正文")
            if (step.evidenceId != null) {
                requireInput(step.evidenceId in evidenceIds, "条目 ${step.id} 必须引用节点 $id 的证据")
            } else {
                requireInput(anchor != null || evidenceIds.isNotEmpty(), "条目 ${step.id} 没有可定位的源码")
            }
        }
    }
}

/** 拼接多张图时只转换证据引用，文件与条目的 ID 始终局限于所属节点和文件。 */
internal fun GraphNode.withMappedEvidence(id: String, key: (String) -> String) = copy(
    id = id,
    evidenceIds = evidenceIds.map(key),
    detailFiles = detailFiles?.map { file ->
        file.copy(steps = file.steps.map { it.copy(evidenceId = it.evidenceId?.let(key)) })
    },
)

/** 问题保存点击时的讲解，后续修改节点或切换条目不会改变问题来源。 */
@Serializable
data class DetailContext(val fileId: String, val fileTitle: String, val stepId: String, val title: String, val body: String)

/** 阅读时才解析锚点和顺序，避免保存重复的源码快照。 */
internal data class NodeDetail(
    val anchor: SourceAnchor,
    val context: DetailContext,
    val index: Int,
    val count: Int,
) {
    val title get() = context.title
    private val line = anchor.lineHint?.plus(anchor.text.take(anchor.focusStart ?: 0).count { it == '\n' })
    val location = anchor.path.substringAfterLast('/').substringAfterLast('\\') +
        (line?.let { ":$it" } ?: "")
}

internal data class DetailPage(val title: String, val steps: List<NodeDetail>)

internal fun UnderstandingGraph.nodeDetails(only: String? = null): Map<String, List<DetailPage>> {
    val index = evidence.associateBy { it.id }
    return buildMap {
        for (node in nodes) {
            if (node.kind == "placeholder" || (only != null && node.id != only)) continue
            // 旧图只把作者写过的说明作为一篇讲解。裸锚点和依赖片段不生成分支。
            val files = node.detailFiles ?: run {
                val notes = node.evidenceIds.mapNotNull { id ->
                    val body = index[id]?.note?.trim()?.takeIf(String::isNotEmpty) ?: return@mapNotNull null
                    DetailStep(id, body.lineSequence().first(), body, id)
                }
                if (notes.isEmpty()) emptyList() else listOf(DetailFile(node.id, node.label, notes))
            }
            if (files.isEmpty()) continue
            val primary = sourceAnchor(node)
            put(node.id, files.map { file ->
                DetailPage(file.title, file.steps.mapIndexed { i, step ->
                    val anchor = step.evidenceId?.let { index.getValue(it).anchor } ?: requireNotNull(primary)
                    NodeDetail(anchor, DetailContext(file.id, file.title, step.id, step.title, step.body), i, file.steps.size)
                })
            })
        }
    }
}
