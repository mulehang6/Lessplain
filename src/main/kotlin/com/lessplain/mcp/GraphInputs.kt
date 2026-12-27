package com.lessplain.mcp

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.vfs.LocalFileSystem
import com.lessplain.ide.UnderstandingService
import com.lessplain.model.SourceAnchor
import com.lessplain.storage.records.expansions
import com.lessplain.storage.sha256
import java.nio.file.Path
import javax.swing.SwingUtilities

/** 源码与上下文在图仓库中按项目保存。所有数据库操作都在后台完成。 */
class GraphInputs internal constructor(private val graph: UnderstandingService) {
    val project get() = graph.project
    private val repository get() = graph.repository

    private fun <T> read(id: String, type: Class<T>, field: String): T {
        val json = repository.connect().use { db ->
            db.prepareStatement("SELECT data FROM graph_inputs WHERE id=? AND kind=?").use {
                it.setString(1, id)
                it.setString(2, field)
                it.executeQuery().use { rows -> if (rows.next()) rows.getString(1) else null }
            }
        } ?: throw GraphInputProblem("NOT_FOUND", field, "引用不存在：$id")
        return repository.gson.fromJson(json, type)
    }

    private val sources = mutableMapOf<String, FrozenSource>()

    private fun save(kind: String, values: Map<String, Any>) {
        if (values.isEmpty() || repository.readOnly) return
        repository.write { db ->
            db.prepareStatement("INSERT OR IGNORE INTO graph_inputs(id,kind,data) VALUES(?,?,?)").use {
                for ((id, value) in values) {
                    it.setString(1, id)
                    it.setString(2, kind)
                    it.setString(3, repository.gson.toJson(value))
                    it.addBatch()
                }
                it.executeBatch()
            }
        }
    }

    internal fun expansions(id: String) = graph.repository.expansions(id)

    fun context(id: String) = read(id, FrozenContext::class.java, "contextId")
    fun source(id: String) = sources.getOrPut(id) { read(id, FrozenSource::class.java, "sourceId") }
    fun saveContext(context: FrozenContext) = context.also { save("contextId", mapOf(it.id to it)) }

    private fun unique(text: String, fragment: String, field: String): Int {
        val index = text.indexOf(fragment)
        requireInputField(fragment.isNotBlank() && index >= 0 && text.indexOf(fragment, index + 1) < 0,
            if (field == "focus") "AMBIGUOUS_FOCUS" else if (index < 0) "TEXT_NOT_FOUND" else "AMBIGUOUS_SOURCE",
            field, "请提供能唯一定位的原文")
        return index
    }

    fun resolve(path: String, context: String, focus: String, commit: String? = null): FrozenSource {
        requireInputField(!repository.readOnly, "READ_ONLY", "path", "项目当前只读，无法创建源码引用")
        val start = unique(context, focus, "focus")
        val relative = path.replace('\\', '/')
        val text = if (commit != null) {
            val git = com.lessplain.explore.changes.RevisionDiff(Path.of(requireNotNull(project.basePath)))
            requireInputField(commit.matches(Regex("[a-f0-9]{40}([a-f0-9]{24})?")) && git.resolve(commit) == commit,
                "INVALID_INPUT", "commit", "请使用本仓库的完整提交 ID")
            git.contents(commit, relative)
                ?: throw GraphInputProblem("SOURCE_NOT_FOUND", "path", "指定提交中没有该文件")
        } else ApplicationManager.getApplication().runReadAction<String> {
            val file = file(path) ?: throw GraphInputProblem("SOURCE_NOT_FOUND", "path", "项目内文件不存在")
            val document = FileDocumentManager.getInstance().getDocument(file)
                ?: throw GraphInputProblem("SOURCE_NOT_FOUND", "path", "无法读取源码文档")
            document.text
        }
        unique(text, context, "context")
        return registerFrozen(SourceAnchor(relative, null, context, sha256(text), focusStart = start, focusEnd = start + focus.length))
    }

    fun anchor(id: String): SourceAnchor {
        val source = source(id)
        return SourceAnchor(source.path, null, source.context, source.version, focusStart = source.start, focusEnd = source.end)
    }

    /** 一次工具请求内去重。同一张图的全部片段只写一个事务。 */
    fun registerAll(anchors: Collection<SourceAnchor>): Map<SourceAnchor, FrozenSource> {
        val snapshots = anchors.associateWith(::freeze)
        val pending = snapshots.values.filterNot { it.id in sources }.associateBy { it.id }
        save("sourceId", pending)
        sources.putAll(pending)
        return snapshots
    }

    fun registerFrozen(anchor: SourceAnchor) = registerAll(listOf(anchor)).getValue(anchor)

    private fun freeze(anchor: SourceAnchor): FrozenSource {
        val source = FrozenSource("", anchor.path, anchor.text, anchor.focusedText,
            anchor.focusStart ?: 0, anchor.focusEnd ?: anchor.text.length, anchor.version)
        return source.copy(id = "src_" + sha256(repository.gson.toJson(source)))
    }

    fun capture(question: String): FrozenContext {
        requireInputField(question.isNotBlank(), "INVALID_INPUT", "question", "问题不能为空")
        val selection = edt {
            val selected = FileEditorManager.getInstance(project).selectedTextEditor ?: return@edt null
            if (!selected.selectionModel.hasSelection()) return@edt null
            val anchor = com.lessplain.ide.source.anchor.captureEditorAnchor(project, selected) ?: return@edt null
            if (anchor.focusStart != null) return@edt anchor
            com.lessplain.ide.source.anchor.captureSourceFocus(selected.document.text, anchor.path,
                selected.selectionModel.selectionStart, selected.selectionModel.selectionEnd, anchor.symbol).let { it.anchor.copy(focusStart = it.start, focusEnd = it.end) }
        }
        val context = if (selection != null) graph.core.captureContext(anchor = selection) else graph.captureCurrentContext()
        val sourceIds = context.anchor?.let { listOf(registerFrozen(it).id) }.orEmpty()
        return saveContext(FrozenContext(context.token, question, sourceIds, context.token, createdAt = context.createdAt, detail = context.detail))
    }

    private fun file(path: String): com.intellij.openapi.vfs.VirtualFile? {
        val base = project.basePath ?: return null
        val root = Path.of(base).toAbsolutePath().normalize()
        if (Path.of(path).isAbsolute) return null
        val target = root.resolve(path).normalize()
        if (!target.startsWith(root)) return null
        val realTarget = try { target.toRealPath().takeIf { it.startsWith(root.toRealPath()) } }
            catch (_: java.io.IOException) { null } ?: return null
        return LocalFileSystem.getInstance().findFileByNioFile(realTarget)
    }
}

/** MCP 后台协程与编辑器共用同一个串行 UI 入口。 */
internal fun <T> edt(action: () -> T): T {
    if (SwingUtilities.isEventDispatchThread()) return com.lessplain.ide.uiRead(action)
    var result: Result<T>? = null
    ApplicationManager.getApplication().invokeAndWait { result = runCatching { com.lessplain.ide.uiRead(action) } }
    return requireNotNull(result).getOrThrow()
}
