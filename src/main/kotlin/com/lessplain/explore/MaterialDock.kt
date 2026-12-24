package com.lessplain.explore

import com.intellij.openapi.ui.Messages
import com.lessplain.core.graph.SourceNode
import com.lessplain.explore.materials.ImportedNode
import com.lessplain.explore.materials.evidencePage
import com.lessplain.explore.materials.loadUA
import com.lessplain.explore.materials.reuse
import com.lessplain.ide.source.copyStaleSource
import com.lessplain.model.*
import com.lessplain.storage.search.GraphReferenceTarget
import com.lessplain.storage.search.MATCH_PAGE
import com.lessplain.storage.sha256
import com.lessplain.ui.components.UnderstandingUiStyle as Theme
import javax.swing.*

internal fun ReadingDock.materials(all: Boolean, q: String = "", offset: Int = 0) {
    val current = record.graph.nodes.firstOrNull { it.id == diagram.currentNodeId }
    load({ service.evidencePage(record, current, all, q, offset) }) { page ->
        val items = page.items
        val search = JTextField(q)
        search.toolTipText = "按节点、符号、路径或标题检索项目，按 Enter 搜索"
        search.addActionListener { materials(true, search.text.trim()) }
        val stale = JCheckBox("本页待核验")
        val model = DefaultListModel<String>()
        val list = rows(model)
        val preview = label("")
        var visible = items
        fun selected() = visible.getOrNull(list.selectedIndex)
        val link = button("回原图") {
            selected()?.let {
                if (it.historical) {
                    Messages.showInfoMessage(project,
                        "${it.record.question}\n${it.node.label} · ${it.anchor.path} @ ${it.anchor.version.take(12)}\n\n${it.anchor.text}",
                        "原始证据 · v${it.record.revision}")
                } else service.openGraphReference(GraphReferenceTarget(it.record.id, it.node.id))
            }
        }
        val repair = button("局部修订") {
            selected()?.let { service.copyStaleSource(SourceNode(it.record, it.node.id)) }
        }
        val reuse = button("带入新问题") {
            val item = selected() ?: return@button
            val question = Messages.showInputDialog(project, "引用「${item.node.label}」继续探索", "新问题", null)
                ?.takeIf { it.isNotBlank() } ?: return@button
            load({ service.reuse(item, question) }, ::copy)
        }
        fun update() {
            val m = selected()
            preview.text = m?.let { "${it.location}  ·  ${it.state}   ${it.anchor.version.take(8)}   ${it.anchor.focusedText.trim().take(150)}" }
                ?: if (current?.citation != null && items.none { it.origin }) "原引用不可用" else "暂无记录"
            preview.toolTipText = com.intellij.openapi.util.text.HtmlChunk.text(preview.text).toString()
            preview.foreground = if (m?.reason == null) Theme.foreground else Theme.warning
            link.text = if (m?.historical == true) "原始版本" else "回原图"
            link.isEnabled = m != null
            repair.isEnabled = m?.reason != null && !m.historical
            reuse.isEnabled = m != null && m.reason == null && !m.historical
        }
        fun refresh() {
            visible = items.filter { !stale.isSelected || it.reason != null }
            model.clear()
            model.addAll(visible.map { item ->
                (if (item.reason != null) "△  " else "") + "${item.match}   ·   " +
                    "${item.node.label}   ·   ${item.title}  v${item.record.revision}   ·   ${item.anchor.path}"
            })
            if (visible.isNotEmpty()) list.selectedIndex = 0
            update()
        }
        list.addListSelectionListener { update() }
        list.open { link.doClick() }
        stale.addActionListener { refresh() }
        val scope = button(if (all) "回到当前节点" else "项目搜索") { materials(!all, if (all) "" else search.text.trim()) }
        val controls = mutableListOf<java.awt.Component>(stale, scope)
        if (offset > 0) controls.add(button("上一页") { materials(all, q, offset - MATCH_PAGE) })
        if (page.hasNext) controls.add(button("下一页") { materials(all, q, offset + MATCH_PAGE) })
        val ua = button("导入") { chooseExternal() }
        if (all) search.putClientProperty("JTextField.placeholderText", "输入关键词，回车搜索")
        refresh()
        showContent(scroller(list), JPanel(java.awt.BorderLayout()).apply {
            add(preview, java.awt.BorderLayout.NORTH)
            add(buttons(link, reuse, repair, ua))
        }, row(search, *controls.toTypedArray()))
    }
}

private fun ReadingDock.chooseExternal() {
    jsonFile { json ->
        load({ loadUA(project, json) }, ::importPreview)
    }
}

internal fun ReadingDock.importPreview(valid: List<ImportedNode>) {
    val list = rows(valid.map { "${it.name}    ${it.anchor.path}:${it.anchor.lineHint}    ${it.commit.take(8)}" })
    val save = button("保存所选") {
        val item = valid.getOrNull(list.selectedIndex) ?: return@button
        // 先在项目作用域校验文档，界面关闭后禁止从写队列等待 PSI。
        service.readBackground({
            val graph = UnderstandingGraph(listOf(GraphNode("origin", item.name, anchor = item.anchor,
                evidenceIds = listOf("ua"))), emptyList(),
                listOf(Evidence("ua", item.anchor, "Understand Anything · ${item.externalId} @ ${item.commit}")))
            com.lessplain.ide.source.anchor.prepareGraphAnchors(project, graph)
        }) { prepared ->
            prepared.onSuccess { graph ->
                service.confirmedWrites.dispatch({
                    com.lessplain.core.UnderstandingCore(service.repository).present(
                        UNDERSTANDING_SCHEMA_REVISION, sha256("ua:${item.commit}:${item.externalId}:${item.anchor}"),
                        "从 ${item.name} 开始探索", graph, "root")
                }) { result ->
                    result.onSuccess { if (!diagram.disposed) service.showRoot(it) }.onFailure { error(it.message.orEmpty()) }
                }
            }.onFailure { error(it.message.orEmpty()) }
        }
    }
    save.isEnabled = valid.isNotEmpty()
    showContent(scroller(list), buttons(button("返回") { materials(true) }, save),
        label("Understand Anything   ·   ${valid.size} 项版本一致且片段唯一"))
}
