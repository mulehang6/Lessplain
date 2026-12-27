package com.lessplain.explore

import com.intellij.openapi.ui.Messages
import com.lessplain.explore.changes.Caller
import com.lessplain.explore.changes.Change
import com.lessplain.explore.changes.RevisionChoice
import com.lessplain.explore.changes.RevisionDiff
import com.lessplain.explore.changes.RevisionPicker
import com.lessplain.explore.changes.Versions
import com.lessplain.explore.changes.callerEvidence
import com.lessplain.explore.changes.callerLocation
import com.lessplain.explore.changes.currentVersions
import com.lessplain.explore.changes.directCallers
import com.lessplain.explore.changes.inScope
import com.lessplain.explore.changes.prioritize
import com.lessplain.explore.changes.reviewNote
import com.lessplain.explore.changes.reviews
import com.lessplain.explore.changes.saveReview
import com.lessplain.explore.changes.showNativeDiff
import com.lessplain.explore.materials.inspectMaterial
import com.lessplain.model.evidenceByNode
import com.lessplain.storage.search.GraphReferenceTarget
import com.lessplain.storage.search.sourceRecords
import java.awt.BorderLayout
import java.awt.GridLayout
import java.nio.file.Path
import javax.swing.*

/** 范围来自当前问题的证据集合。文件内其他改动可以检查，不能自动归属于某个图节点。 */
internal fun ReadingDock.revisions(edit: Boolean = false) {
    if (record.graph.evidenceByNode().values.all { it.isEmpty() }) {
        return showContent(label("这张图没有可比较的源码依据。可进入源码子图核对，或让 Agent 比较两个版本。"))
    }
    val last = comparison
    if (!edit && !last.isNullOrEmpty()) return changes(last)
    val root = project.basePath ?: return showContent(label("当前项目没有可用的 Git 工作目录"))
    load({ RevisionDiff(Path.of(root)).choices() }) { options ->
        val basis = record.basis?.takeIf { it.kind == "comparison" }
        val fixed = basis?.let { Versions(requireNotNull(it.base), requireNotNull(it.head)) }
        showRevisions(last?.firstOrNull()?.file?.versions ?: fixed, options)
    }
}

private fun ReadingDock.showRevisions(previous: Versions?, options: List<RevisionChoice>) {
    fun picker(label: String, initial: String) = RevisionPicker(label, initial, options) { current ->
        Messages.showInputDialog(project, "提交、分支或标签", "输入$label", null, current, null)
    }
    val base = picker("基准版本", previous?.base ?: "HEAD~1")
    val head = picker("目标版本", previous?.head ?: "HEAD")
    val refs = JPanel(GridLayout(1, 2, 6, 0)).apply { add(base.component); add(head.component) }
    val info = label("基准 → 目标   ·   先看与当前图证据重叠的改动")
    val compare = button("比较") {
        val a = base.ref
        val b = head.ref
        info.text = "正在读取 Git 版本…"
        load({ RevisionDiff(Path.of(requireNotNull(project.basePath))).compare(record.graph, a, b) }) {
            comparison = it
            if (it.isEmpty()) info.text = "范围内没有文本变更"
            else changes(it)
        }
    }
    showContent(row(refs, compare), top = info)
}

internal fun ReadingDock.changes(all: List<Change>, focus: Int = 0, other: Boolean = false) {
    val items = all.inScope(other)
    val toggle = button(if (other) "问题内 · ${all.size - items.size}" else "同文件其他 · ${all.size - items.size}") {
        changes(all, other = !other)
    }
    toggle.toolTipText = "按固定版本和关注片段的行范围分开。其他改动可能仍有影响，需另外核对。"
    val edit = button("换版本") { revisions(true) }
    layers.changes = items.flatMapTo(mutableSetOf()) { it.nodes }
    diagram.repaint()
    if (items.isEmpty()) {
        showContent(label(if (other) "没有其他改动" else "没有命中当前证据。版本不同或片段外的改动可在同文件其他中检查。"),
            buttons(toggle, edit))
        return
    }
    val graph = record.graph
    val byId = graph.nodes.associateBy { it.id }
    val list = rows(items.map { change ->
        val labels = change.nodes.joinToString("、") { byId.getValue(it).label }.ifBlank { "仅同文件" }
        "$labels    ${change.delta}    ${change.location}"
    })
    list.selectedIndex = focus
    list.ensureIndexIsVisible(focus)
    val code = label("")
    val details = label("")
    fun selected() = items[list.selectedIndex]
    fun update() {
        val item = selected()
        code.text = item.summary
        code.toolTipText = com.intellij.openapi.util.text.HtmlChunk.text(item.summary).toString()
        details.text = "${if (other) "归属未定" else "问题内"} · ${items.size}    ${item.file.versions.label}"
        details.toolTipText = details.text
        item.nodes.firstOrNull()?.let { layers.jump(it) }
    }
    fun openDiff(fragment: Boolean) {
        val item = selected()
        showNativeDiff(project, item, item.nodes.associateWith { byId.getValue(it).label }, fragment) { id ->
            if (!diagram.disposed) layers.jump(id)
            service.openGraphReference(GraphReferenceTarget(record.id, id))
        }
    }
    val diff = button("片段 Diff") { openDiff(true) }.apply {
        toolTipText = "仅当前 Git 改动块和前后最多三行相同上下文。块内可能包含多项修改。"
    }
    val whole = button("整文件 Diff") { openDiff(false) }
    list.open { diff.doClick() }
    list.addListSelectionListener { if (!it.valueIsAdjusting && list.selectedIndex >= 0) update() }
    val impact = button("查引用") {
        val item = selected()
        load({ directCallers(project, item) }) { impact(item, it) }
    }
    val review = button("审查") { review(selected(), null) }
    showContent(scroller(list), JPanel(BorderLayout()).apply {
        add(code, BorderLayout.NORTH)
        add(buttons(diff, impact, whole, review, button("受影响材料") { affected(selected()) }))
    }, row(details, toggle, button("审查顺序") { reviewOrder(items, list.selectedIndex) }, edit))
    update()
}

private fun ReadingDock.back(change: Change) = button("返回") {
    locateChange(change)
}

private fun ReadingDock.locateChange(change: Change) {
    val other = change.nodes.isEmpty()
    comparison?.let { changes(it, it.inScope(other).indexOf(change).coerceAtLeast(0), other) }
}

private fun ReadingDock.affected(change: Change) {
    load({
        service.repository.sourceRecords(setOf(change.file.path),
            setOf(change.file.oldVersion, change.file.newVersion)).flatMap { r ->
            val sources = r.graph.evidenceByNode()
            r.graph.nodes.mapNotNull { n ->
                val hit = sources.getValue(n.id).any { change.file.overlaps(change.hunk, it) }
                if (hit) inspectMaterial(project, r, n) else null
            }
        }
    }) { hits ->
        val list = rows(hits.map { "${it.title}   ·   ${it.node.label}   ·   ${it.location}   ·   ${it.state}" })
        fun selected() = hits.getOrNull(list.selectedIndex)
        val open = button("定位") {
            selected()?.let { service.openGraphReference(GraphReferenceTarget(it.record.id, it.node.id)) }
        }
        list.open { open.doClick() }
        showContent(scroller(list), buttons(back(change), open,
            button("复制局部修订") { selected()?.let { m ->
                copy(mapOf("task" to "核验以下片段，只修订受影响节点及依赖，保留历史。使用 lessplain_graph_update。",
                    "id" to m.record.id, "expectedRevision" to m.record.revision, "nodeId" to m.node.id,
                    "comparison" to change.file.versions, "prior" to m.anchor, "change" to change.summary))
            } }), label("${hits.size} 份证据与变更区间重叠"))
    }
}

private fun ReadingDock.impact(change: Change, callers: List<Caller>) {
    val list = rows(callers.map { "${it.label}    ${it.excerpt}" })
    val code = label(callers.firstOrNull()?.excerpt.orEmpty())
    list.addListSelectionListener { code.text = callers.getOrNull(list.selectedIndex)?.excerpt.orEmpty() }
    val handoff = button("复制单条路径") {
        val caller = callers[list.selectedIndex]
        load({
            val files = currentVersions(project, setOf(change.file.path, caller.path))
            require(files[caller.path] == caller.version &&
                files[change.file.path] == change.file.newVersion) { "源码已变化，请重新查引用" }
            val git = RevisionDiff(Path.of(requireNotNull(project.basePath)))
            val snapshot = requireNotNull(git.contents(change.file.versions.head, caller.path)) { "目标提交中找不到调用方" }
            val related = service.callerEvidence(caller, snapshot)
            mapOf("task" to "只分析此直接引用。先解释行为差异，再给出可能影响、反例及可核验的测试，引用属于静态候选。",
                "versions" to change.file.versions, "graphId" to record.id, "nodes" to change.nodes,
                "change" to change.summary, "location" to change.location, "caller" to caller, "related" to related)
        }, ::copy)
    }
    handoff.isEnabled = callers.isNotEmpty()
    val locate = button("定位引用") {
        val caller = callers.getOrNull(list.selectedIndex) ?: return@button
        load({ callerLocation(project, caller) }) { navigate ->
            runCatching { com.lessplain.ide.uiRead(navigate) }.onFailure { error(it.message ?: "定位失败") }
        }
    }.apply { isEnabled = callers.isNotEmpty() }
    list.open { if (locate.isEnabled) locate.doClick() }
    val inspect = button("审查此路径") { review(change, callers[list.selectedIndex]) }.apply { isEnabled = callers.isNotEmpty() }
    showContent(scroller(list), JPanel(BorderLayout()).apply {
        add(code, BorderLayout.NORTH)
        add(buttons(back(change), locate, handoff, inspect))
    }, label("IDE 直接引用   ·   ${callers.size} 个静态候选   ·   ${change.file.versions.label}"))
}

private fun ReadingDock.review(change: Change, caller: Caller?) {
    load({
        val notes = service.repository.reviews(record.id, change).filter { caller == null || it.caller == caller }
        val hashes = currentVersions(project, notes.flatMapTo(mutableSetOf()) { it.versions.keys })
        notes.map { it to it.valid(record.revision, hashes) }
    }) { history ->
        val kinds = listOf("变更意图", "Agent 推断", "规格", "测试记录", "人工核验")
        val missing = kinds.filterNot { key -> history.any { it.first.kind == key && it.second && it.first.caller == caller } }
        val list = rows(history.map { (note, valid) ->
            val state = when {
                !valid -> "待核验"
                note.kind == "人工核验" -> "人工已核验"
                else -> "版本一致"
            }
            val path = note.caller?.let { "  ${it.path}:${it.line}" }.orEmpty()
            "${note.kind}   ·   $state$path    ${note.detail}"
        })
        val kind = JComboBox(kinds.toTypedArray())
        val add = button("记录依据") {
            val selected = kind.selectedItem.toString()
            val detail = Messages.showInputDialog(project, "记录来源、结论和适用范围", selected, null)
                ?.trim()?.takeIf { it.isNotEmpty() } ?: return@button
            val path = if (selected == "测试记录" || selected == "规格") {
                Messages.showInputDialog(project, "项目内证据文件的相对路径", selected, null)
                    ?.trim()?.takeIf { it.isNotEmpty() } ?: return@button
            } else null
            // PSI 读取可能等待界面线程，必须在进入关闭时排空的写队列之前完成。
            service.readBackground({ reviewNote(project, record, change, caller, selected, detail, path) }) { prepared ->
                prepared.onSuccess { note ->
                    service.confirmedWrites.dispatch({ service.repository.saveReview(note) }) { result ->
                        result.onSuccess { if (!diagram.disposed && list.isShowing) review(change, caller) }
                            .onFailure { error(it.message.orEmpty()) }
                    }
                }.onFailure { error(it.message.orEmpty()) }
            }
        }
        list.open {
            history.getOrNull(list.selectedIndex)?.first?.let { n ->
                Messages.showInfoMessage(project, n.detail + "\n" + n.versions.entries.joinToString("\n") {
                    "${it.key} @ ${it.value.take(8)}"
                }, n.kind)
            }
        }
        val gaps = if (missing.isEmpty()) "已覆盖全部类别" else "未记录或待核验  " + missing.joinToString("、")
        showContent(scroller(list), buttons(back(change), kind, add),
            label("${caller?.label ?: change.location}   ·   $gaps"))
    }
}

private fun ReadingDock.reviewOrder(items: List<Change>, focus: Int) {
    load({
        val notes = items.map { service.repository.reviews(record.id, it) }
        val versions = currentVersions(project, notes.flatten().flatMapTo(mutableSetOf()) { it.versions.keys })
        items.indices.map { prioritize(items[it], record, notes[it], versions) }.sortedByDescending { it.rank }
    }) { order ->
        val list = rows(order.map { "${it.change.location}    ${it.reasons.joinToString(" · ")}" })
        fun selected() = order[list.selectedIndex].change
        fun locate() = locateChange(selected())
        list.open(::locate)
        showContent(scroller(list), buttons(back(items[focus]), button("定位") { locate() },
            button("审查") { review(selected(), null) }), label("建议先看   ·   旧依据变化、测试缺口与分支"))
    }
}
