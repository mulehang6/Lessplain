package com.lessplain.explore.materials

import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.util.Disposer
import com.intellij.util.ui.JBUI
import com.lessplain.core.graph.SourceNode
import com.lessplain.explore.button
import com.lessplain.explore.label
import com.lessplain.explore.onText
import com.lessplain.explore.open
import com.lessplain.explore.row
import com.lessplain.explore.rows
import com.lessplain.explore.scroller
import com.lessplain.ide.UnderstandingService
import com.lessplain.ide.source.copyStaleSource
import com.lessplain.storage.search.GraphReferenceTarget
import com.lessplain.storage.search.MaterialLocation
import com.lessplain.storage.search.locationsUnder
import java.awt.BorderLayout
import javax.swing.*

/** 项目树保留物理目录。主动打开职责视图后，仅为选中的一条索引项读取原图和核验依据。 */
internal fun UnderstandingService.browseLocations(scope: String, initialRole: String? = null, query: String = "") {
    readBackground({ repository.locationsUnder(scope) }) { result ->
        result.onSuccess { showLocations(it, scope, initialRole, query) }
            .onFailure { contentActions.notifyQuestionCopy(it.message ?: "读取项目材料失败", true) }
    }
}

private fun UnderstandingService.showLocations(
    items: List<MaterialLocation>, scope: String, initialRole: String?, query: String,
) {
    val field = JTextField(query).apply {
        putClientProperty("JTextField.placeholderText", "搜索职责、符号、路径或问题")
    }
    val roles = items.map { it.role }.distinct()
    val role = JComboBox((listOf("全部职责") + roles).toTypedArray()).apply {
        preferredSize = JBUI.size(180, preferredSize.height)
        if (initialRole != null && initialRole in roles) selectedItem = initialRole
    }
    val model = DefaultListModel<String>()
    val list = rows(model)
    val state = label("")
    val panel = JPanel(BorderLayout(0, JBUI.scale(6))).apply {
        preferredSize = JBUI.size(660, 360)
        border = JBUI.Borders.empty(8)
        add(row(field, role), BorderLayout.NORTH)
        add(scroller(list))
    }
    val popup = JBPopupFactory.getInstance().createComponentPopupBuilder(panel, field)
        .setTitle("按职责查找   ·   ${scope.ifBlank { "全项目" }}").setResizable(true).setRequestFocus(true).createPopup()
    var visible = items
    var job: AutoCloseable? = null
    var generation = 0
    var material: Material? = null
    val open = button("打开节点") {
        val ref = material?.citation ?: return@button
        popup.cancel()
        openGraphReference(GraphReferenceTarget(ref.recordId, ref.nodeId))
    }
    val update = button("复制局部修订") {
        val m = material ?: return@button
        popup.cancel()
        copyStaleSource(SourceNode(m.record, m.node.id))
    }
    val actions = mutableListOf(open, update)
    if (scope.isNotBlank()) actions += button("全项目") {
        val group = roles.getOrNull(role.selectedIndex - 1)
        val term = field.text
        popup.cancel()
        browseLocations("", group, term)
    }
    panel.add(row(state, *actions.toTypedArray()), BorderLayout.SOUTH)
    fun status(message: String) {
        state.text = message
        state.toolTipText = com.intellij.openapi.util.text.HtmlChunk.text(message).toString()
        open.isEnabled = material != null
        update.isEnabled = material?.reason != null
    }
    fun preview() {
        val token = ++generation
        job?.close()
        material = null
        val entry = visible.getOrNull(list.selectedIndex)
        if (entry == null) {
            status(if (items.isEmpty()) "此范围暂无已探索的节点" else "没有匹配项")
            return
        }
        status("正在核验所选节点…")
        job = readBackground({
            val ref = entry.citation
            val record = repository.getRecord(ref.recordId)
            require(record.revision == ref.revision) { "材料已更新，请重新打开职责视图" }
            val node = record.graph.nodes.single { it.id == ref.nodeId }
            requireNotNull(inspectMaterial(project, record, node)) { "节点没有可定位的源码" }
        }) { result ->
            if (generation == token && !popup.isDisposed) {
                result.onSuccess {
                    material = it
                    status("${visible.size} 项  ·  ${it.location}  ·  ${it.state}")
                }.onFailure { status(it.message ?: "核验失败") }
            }
        }
    }
    fun search() {
        val group = roles.getOrNull(role.selectedIndex - 1)
        val term = field.text
        visible = items.filter { it.matches(group, term) }
        list.valueIsAdjusting = true
        model.clear()
        model.addAll(visible.map { it.description })
        if (visible.isNotEmpty()) list.selectedIndex = 0
        list.valueIsAdjusting = false
        if (visible.isEmpty()) preview()
    }
    list.addListSelectionListener { if (!it.valueIsAdjusting) preview() }
    list.open { open.doClick(0) }
    role.addActionListener { search() }
    field.onText(::search)
    field.addActionListener { open.doClick(0) }
    Disposer.register(popup) {
        generation++
        job?.close()
    }
    search()
    popup.showCenteredInCurrentWindow(project)
}
