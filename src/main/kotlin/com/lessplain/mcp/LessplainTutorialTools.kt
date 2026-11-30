package com.lessplain.mcp

import com.intellij.mcpserver.McpToolCallResult
import com.intellij.mcpserver.annotations.McpDescription
import com.intellij.mcpserver.annotations.McpTool
import com.lessplain.tutorial.*
import com.lessplain.tutorial.annotation.isEmptyDraft
import com.lessplain.tutorial.markdown.sourceIds
import com.lessplain.tutorial.persistence.TutorialUnreadScope
import com.lessplain.tutorial.reading.TUTORIAL_STALE_SOURCE_MESSAGE
import com.lessplain.tutorial.markdown.tutorialSteps
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class LessplainTutorialTools : LessplainAnnotationSupport() {
    @McpTool(name = "lessplain_tutorial_create")
    @McpDescription("原子校验并创建 Markdown 教程及全部插图和教学模拟。为 lessplain://diagram/id、lessplain://simulation/id 的图片引用填写可读标题，供源码气泡的浮窗入口使用。源码链接使用 lessplain://source/sourceId。")
    suspend fun tutorialCreate(
        @McpDescription("冻结上下文的 contextId。") contextId: String,
        @McpDescription("教程标题。") title: String,
        @McpDescription("完整的 Markdown 正文。") markdown: String,
        @McpDescription("正文引用的插图。") diagrams: List<TutorialDiagram> = emptyList(),
        @McpDescription("正文引用的预设教学模拟。") simulations: List<TutorialSimulation> = emptyList(),
        @McpDescription("首次放置的目录名称，从外到内。图的配套教程默认使用图标题，追问子图依次使用根图标题、子图标题。") folderPath: List<String> = emptyList(),
    ): McpToolCallResult = writeResult("tutorial_create",
        listOf(contextId, title, markdown, diagrams, simulations).let { if (folderPath.isEmpty()) it else it + listOf(folderPath) },
        afterCommit = { key, reply ->
            val record = reply.getValue("data").jsonObject.getValue("tutorial").jsonObject
            val id = record.getValue("id").jsonPrimitive.content
            val steps = tutorialSteps(record.getValue("markdown").jsonPrimitive.content).mapTo(linkedSetOf()) { it.id }
            tutorialResultSaved(key, id, false, unreadStepIds = steps, unreadFile = steps.isEmpty())
        }) { requestKey ->
        tutorialRequire(folderPath.all { it.isNotBlank() }, "EMPTY_TITLE", "folderPath", "目录名称不能为空")
        val service = tutorial()
        val record = service.create(contextId, title, markdown, TutorialResourceState(diagrams, simulations), requestKey)
        edt { service.catalog.placeNew(record.id, record.title, folderPath); service.changed(record.id) }
        mapOf("tutorial" to record, "resources" to service.store.resource(record.id))
    }

    @McpTool(name = "lessplain_tutorial_read")
    @McpDescription("搜索教程，按 ID 读取正文或资源，或读取教程侧批注和追问。教程列表和详情的失效源码在 sources 中附有 sourceIssue。")
    suspend fun read(
        @McpDescription("教程或完整资源 ID，如 tut_x/diagrams/a。省略时查询列表。") id: String? = null,
        @McpDescription("materials 或 annotations。") view: String = "materials",
        @McpDescription("在教程列表搜索标题或正文。") query: String = "",
        @McpDescription("annotations 下筛选 question 或 note，空字符串返回两种。") kind: String = "",
        @McpDescription("批注状态，如 pending。") status: String = "",
        @McpDescription("每页条数，1 到 100。") limit: Int = 20,
        @McpDescription("查询下一页使用的 nextCursor。") cursor: String = "",
    ): McpToolCallResult = when (view) {
        "annotations" -> tutorialAnnotations(id, kind, status, limit, cursor)
        "materials" -> result {
            val service = tutorial()
            val store = service.store
            val data = when {
                id == null -> {
                    val start = pageStart(limit, cursor)
                    val items = store.list().filter { it.title.contains(query, true) || it.markdown.contains(query, true) }
                        .sortedWith(compareByDescending<TutorialRecord> { it.createdAt }.thenByDescending { it.id })
                    val visible = items.drop(start).take(limit)
                    val sources = readSources(service, visible.flatMap { it.sourceIds })
                    page(visible.map {
                        mapOf("id" to it.id, "title" to it.title, "revision" to it.revision, "sources" to it.sourceIds.map(sources::getValue))
                    }, items.size, start)
                }
                id.contains("/diagrams/") -> store.resource(id.substringBefore('/')).diagrams.find { it.id == id.substringAfterLast('/') }
                    ?: throw TutorialProblem("NOT_FOUND", "id", "插图不存在")
                id.contains("/simulations/") -> store.resource(id.substringBefore('/')).simulations.find { it.id == id.substringAfterLast('/') }
                    ?: throw TutorialProblem("NOT_FOUND", "id", "模拟不存在")
                else -> {
                    val record = store.record(id)
                    val resources = store.resource(id)
                    val sources = readSources(service, record.sourceIds)
                    mapOf("tutorial" to record, "sources" to record.sourceIds.map(sources::getValue),
                        "annotations" to store.annotations(id).filterNot { it.isEmptyDraft }.map {
                            mapOf("id" to it.id, "kind" to it.kind, "status" to it.status, "orphaned" to it.orphaned)
                        }, "resources" to mapOf(
                            "diagrams" to resources.diagrams.map { mapOf("id" to "$id/diagrams/${it.id}", "revision" to it.revision) },
                            "simulations" to resources.simulations.map { mapOf("id" to "$id/simulations/${it.id}", "revision" to it.revision) },
                        ))
                }
            }
            if (id != null) store.flush()
            data
        }
        else -> invalid("view", "view 为 materials 或 annotations")
    }

    private fun readSources(service: TutorialService, ids: List<String>): Map<String, Any> {
        val sources = ids.distinct().map(service.store::source)
        val stale = service.sources.staleSourceIds(sources)
        return sources.associate { source ->
            source.id to sourceResult(source, TUTORIAL_STALE_SOURCE_MESSAGE.takeIf { source.id in stale })
        }
    }

    @McpTool(name = "lessplain_tutorial_update")
    @McpDescription("每次提交一项：按唯一原文改正文、保存一项插图或模拟，或回答教程追问。")
    suspend fun update(
        @McpDescription("正文或资源所属的教程 ID。") id: String? = null,
        @McpDescription("正文或资源的当前版本，新资源用 0。") expectedRevision: Int? = null,
        @McpDescription("按顺序执行的定点替换，每项包含唯一的 find 和替换文本 replace。") edits: List<TutorialEdit>? = null,
        @McpDescription("待新增或替换的插图，包含资源 ID 和 graph。") diagram: TutorialDiagram? = null,
        @McpDescription("待新增或替换的预设教学模拟，包含资源 ID、language、code、scenarios。") simulation: TutorialSimulation? = null,
        @McpDescription("回答教程追问，包含 questionId 和 markdown，可附 materialId。") answer: LessplainAnswerInput? = null,
    ): McpToolCallResult {
        if (listOf(edits, diagram, simulation, answer).count { it != null } != 1) {
            return invalid("update", "每次指定 edits、diagram、simulation 或 answer 之一")
        }
        if (answer != null) {
            if (id != null || expectedRevision != null) return invalid("id", "答复只使用 questionId")
            return answerTutorial(answer)
        }
        if (id.isNullOrBlank() || expectedRevision == null) return invalid("id", "更新教程或资源需要 id 和 expectedRevision")
        val notify: suspend (String, kotlinx.serialization.json.JsonObject) -> Unit = { key, reply ->
            val scope = reply["unread"]?.let { gson.fromJson(it.toString(), TutorialUnreadScope::class.java) }
            if (scope == null || scope.file || scope.stepIds.isNotEmpty()) {
                tutorialResultSaved(key, id, true, unreadStepIds = scope?.stepIds, unreadFile = scope?.file == true)
            }
            if (scope != null && scope.removedStepIds.isNotEmpty()) {
                val graphs = graph()
                val current = tutorialSteps(tutorial().store.record(id).markdown).map { it.id }.toSet()
                if (graphs.resultInbox.removeTutorialSteps(id, scope.removedStepIds - current)) graphs.notifyChanged()
            }
        }
        return when {
            edits != null -> writeResult("tutorial_edit", listOf(id, expectedRevision, edits), targetId = id, afterCommit = notify) { key ->
                tutorial().edit(id, expectedRevision, edits, key)
            }
            diagram != null -> writeResult("diagram_save", listOf(id, diagram.id, expectedRevision, diagram.graph), targetId = id, afterCommit = notify) { key ->
                val service = tutorial()
                diagram.graph.sourceIds().forEach(service.store::source)
                service.store.saveDiagram(id, diagram, expectedRevision, key).also { service.changed(id) }
            }
            else -> {
                val value = requireNotNull(simulation)
                writeResult("simulation_save", listOf(id, value.id, expectedRevision, value.language, value.code, value.scenarios), targetId = id, afterCommit = notify) { key ->
                    val service = tutorial()
                    service.store.saveSimulation(id, value, expectedRevision, key).also { service.changed(id) }
                }
            }
        }
    }

    @McpTool(name = "lessplain_tutorial_delete")
    @McpDescription("按教程 ID 和当前正文版本删除教程及专属资源、批注。只在用户明确要求时调用。")
    suspend fun delete(
        id: String,
        expectedRevision: Int,
        @McpDescription("同时清理此次删除后为空的祖先目录，默认保留目录。") pruneEmptyFolders: Boolean = false,
    ): McpToolCallResult = result {
        tutorialRequire(id.startsWith("tut_") && expectedRevision > 0, "INVALID_INPUT", "id", "需要教程 ID 和当前正文版本")
        tutorial().deleteFromTool(id, expectedRevision, pruneEmptyFolders)
        mapOf("id" to id, "deleted" to true)
    }
}
