package com.lessplain.explore

import com.intellij.icons.AllIcons
import com.lessplain.diagram.interaction.updateTimer
import com.intellij.openapi.fileChooser.FileChooserFactory
import com.intellij.openapi.fileChooser.FileSaverDescriptor
import com.lessplain.ui.components.UnderstandingUiStyle as Theme
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import javax.swing.*

/** 导入只解析数据。执行入口始终由用户在自己的项目环境中选择。 */
internal fun ReadingDock.runtime() {
    val run = log
    val generate = button("导出记录器") {
        val dialog = FileChooserFactory.getInstance().createSaveFileDialog(
            FileSaverDescriptor("保存 Python 记录器", "在项目根目录用 Python 3.10+ 运行", "py"), project)
        val file = dialog.save(null as com.intellij.openapi.vfs.VirtualFile?, "record.py")?.file ?: return@button
        service.confirmedWrites.dispatch({
            Files.writeString(file.toPath(), record.recorder(), StandardOpenOption.CREATE_NEW)
        }) { result ->
            if (!diagram.disposed) result.onSuccess {
                service.contentActions.notifyQuestionCopy("已保存。请按示例运行，再导入 lessplain-run.json", false)
            }.onFailure { error("无法创建记录器，请确认文件名未占用 · ${it.message}") }
        }
    }
    val loadRun = button("导入运行") {
        jsonFile { json ->
            load({
                val events = record.parseRun(json)
                val probes = events.events.map { it.at }.distinct()
                val hashes = currentVersions(project, probes.mapTo(mutableSetOf()) { it.path })
                events to probes.any { hashes[it.path] != it.version }
            }) { (events, changed) ->
                log = events
                runStale = changed
                lastEvent = 0
                runtime()
            }
        }
    }
    if (run == null) {
        val example = JTextField("python record.py --watch i,total -- main.py").apply { isEditable = false }
        val count = record.probes().size
        generate.isEnabled = count > 0
        showContent(example, buttons(generate, loadRun), label(
            if (count == 0) "此版本需带 Python 源码行的图"
            else "$count 个观测点  ·  导出后在项目根目录运行，再导入 JSON，无需断点"))
        return
    }
    diagram.routeNavigation?.cancelChoice()
    layers.observations = run.counts()
    val events = run.events
    val position = JSlider(0, events.lastIndex, lastEvent).apply {
        toolTipText = "按观测事件的先后顺序回放，拖动后松开定位。间距不表示耗时。"
        getAccessibleContext().accessibleName = "观测事件序号"
    }
    val text = label("")
    val values = JTextField().apply { isEditable = false }
    values.toolTipText = "当前行执行前的局部变量。未采集的值不作推测。"
    val prev = button("上一条", AllIcons.Actions.Back) { position.value-- }
    val next = button("下一条", AllIcons.Actions.Forward) { position.value++ }
    fun step() {
        lastEvent = position.value
        val e = events[lastEvent]
        layers.traceEdges = run.edgeAt(record, lastEvent)
        val visits = events.take(e.seq).count { it.at.node == e.at.node }
        val status = when (run.status) {
            "complete" -> "回放"
            "exception" -> "异常结束"
            else -> "已截断"
        }
        val prefix = if (runStale) "旧版运行 · 待核验" else status
        text.text = "$prefix   事件 ${e.seq} / ${events.size}   ·   ${e.at.path}:${e.at.line}   ·   本行第 $visits 次   ·   ${e.at.version.take(8)}"
        text.toolTipText = com.intellij.openapi.util.text.HtmlChunk.text(listOfNotNull(text.text, run.entry, run.runId).joinToString(" · ")).toString()
        values.text = e.values.entries.joinToString("      ") { (k, v) -> "$k = $v" }.ifBlank { "此行执行前没有指定变量" }
        values.caretPosition = 0
        prev.isEnabled = lastEvent > 0
        next.isEnabled = lastEvent < events.lastIndex
        diagram.setStepAvailability(prev.isEnabled, next.isEnabled)
        layers.jump(e.at.node)
        diagram.updateTimer()
    }
    text.foreground = if (runStale) Theme.warning else Theme.success
    layers.replayStep = { delta -> position.value += delta }
    position.addChangeListener { if (!position.valueIsAdjusting) step() }
    layers.onHit = hit@{ id ->
        val indices = events.indices.filter { events[it].at.node == id }
        if (indices.isEmpty()) {
            service.contentActions.notifyQuestionCopy("本次运行未观测到此节点", false)
            return@hit
        }
        val hits = rows(indices.map { i -> "#${i + 1}   ${events[i].values}" })
        fun pick() {
            lastEvent = indices[hits.selectedIndex]
            runtime()
        }
        hits.open(::pick)
        showContent(scroller(hits), buttons(button("返回") { runtime() }, button("跳到命中") { pick() }))
    }
    showContent(row(values, label("行执行前")), row(position, prev, next), row(text, loadRun))
    step()
}
