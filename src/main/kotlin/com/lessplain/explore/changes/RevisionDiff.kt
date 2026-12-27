package com.lessplain.explore.changes

import com.lessplain.model.UnderstandingGraph
import com.lessplain.model.evidenceByNode
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/** 只允许本地修订和字面路径。两个名字各解析一次，比较、读取和审查都用完整对象 ID。 */
internal class RevisionDiff(private val root: Path) {
    private fun git(vararg args: String): String {
        val proc = ProcessBuilder(listOf("git", "--no-pager", "--literal-pathspecs") + args)
            .directory(root.toFile()).redirectErrorStream(true).start()
        // 在读取管道之前安排超时，避免未结束的 Git 一直占用后台任务。
        val watchdog = java.util.concurrent.CompletableFuture.delayedExecutor(20, TimeUnit.SECONDS)
        watchdog.execute { if (proc.isAlive) proc.destroyForcibly() }
        proc.outputStream.close()
        try {
            val bytes = proc.inputStream.use { it.readNBytes(4_000_001) }
            require(bytes.size <= 4_000_000) { "单文件或补丁过大" }
            require(proc.waitFor(10, TimeUnit.SECONDS) && proc.exitValue() == 0) {
                "无法读取 Git 版本 · " + bytes.decodeToString().take(160)
            }
            return bytes.decodeToString(throwOnInvalidSequence = true).replace("\r\n", "\n")
        } finally {
            if (proc.isAlive) proc.destroyForcibly()
        }
    }

    /** 只读本地引用，完整引用名区分同名标签和分支。 */
    fun choices(): List<RevisionChoice> = buildList {
        add(RevisionChoice("HEAD", "当前提交"))
        add(RevisionChoice("HEAD~1", "上一个提交"))
        val refs = git("for-each-ref", "--sort=-committerdate", "--format=%(refname)",
            "refs/heads", "refs/remotes", "refs/tags")
        refs.lineSequence().filter(String::isNotBlank).forEach { ref ->
            val category = when {
                ref.startsWith("refs/heads/") -> "本地分支"
                ref.startsWith("refs/remotes/") -> "远程分支"
                else -> "标签"
            }
            add(RevisionChoice(ref, category))
        }
        git("log", "-50", "--no-show-signature", "--format=%H%x09%s", "HEAD").lineSequence()
            .filter { it.substringBefore('\t').matches(OBJECT_ID) }
            .forEach { add(RevisionChoice(it.substringBefore('\t'), it.substringAfter('\t').take(96))) }
    }

    /** 排除插件自身的数据库，避免首次建图就把工作区误判为有修改。 */
    fun dirty(): Boolean = git("status", "--porcelain=v1", "-z", "--untracked-files=all", "--", ".")
        .splitToSequence(0.toChar()).any { it.length > 3 && !it.substring(3).startsWith(prefix + ".idea/lessplain/") }

    fun isFullCommit(id: String): Boolean = id.matches(OBJECT_ID) && resolve(id) == id

    fun resolve(ref: String): String {
        require(ref.matches(Regex("[a-zA-Z0-9_][a-zA-Z0-9_./~^-]{0,199}")) ||
            ref.matches(Regex("""refs/(heads|remotes|tags)/[^\s:@^~?*\[\\]+"""))) { "请输入本地提交、分支或标签" }
        return git("rev-parse", "--verify", "--end-of-options", "$ref^{commit}").trim().also {
            require(it.matches(OBJECT_ID)) { "版本解析失败" }
        }
    }

    private val prefix by lazy { git("rev-parse", "--show-prefix").trimEnd() }

    fun contents(commit: String, path: String): String? {
        require(commit.matches(OBJECT_ID)) { "需要完整提交 ID" }
        checkPath(path)
        if (git("ls-tree", "-z", commit, "--", path).isEmpty()) return null
        return blob("$commit:$prefix$path")
    }

    private fun checkPath(path: String) {
        require(path.split('/', '\\').none { it == ".." || it.isBlank() || ':' in it } && '\u0000' !in path)
    }

    private fun blob(id: String): String {
        if (id.all { it == '0' }) return ""
        return git("cat-file", "blob", id).also { require('\u0000' !in it) { "不支持二进制文件" } }
    }

    /** Git 一次列出一批字面路径中变化的对象。-z 保留空格、非 ASCII 与换行，--relative 支持子项目。 */
    private fun changedBlobs(paths: Set<String>, versions: Versions): Map<String, Pair<String, String>> = buildMap {
        val batch = mutableListOf<String>()
        var length = 0
        fun flush() {
            if (batch.isEmpty()) return
            val raw = git("diff", "--no-color", "--no-ext-diff", "--no-textconv", "--no-renames", "--relative",
                "--raw", "--no-abbrev", "-z", versions.base, versions.head, "--", *batch.toTypedArray())
            val fields = raw.split('\u0000')
            require(fields.size % 2 == 1 && fields.last().isEmpty()) { "无法解析 Git 文件列表" }
            for (i in 0 until fields.lastIndex step 2) {
                val meta = fields[i].split(' ')
                require(meta.size == 5 && meta[2].matches(OBJECT_ID) && meta[3].matches(OBJECT_ID))
                put(fields[i + 1], meta[2] to meta[3])
            }
            batch.clear()
            length = 0
        }
        for (path in paths) {
            checkPath(path)
            // 留出 Windows 命令行引号与 Git 参数的余量。
            if (length + path.length > 12_000) flush()
            batch.add(path)
            length += path.length + 3
        }
        flush()
    }

    fun compare(graph: UnderstandingGraph, base: String, head: String): List<Change> {
        val versions = Versions(resolve(base), resolve(head))
        val refs = graph.evidenceByNode().flatMap { (id, sources) -> sources.map { id to it } }
            .groupBy { it.second.path.replace('\\', '/') }
        val changed = changedBlobs(refs.keys, versions)
        return refs.flatMap { (path, anchors) ->
            val (before, after) = changed[path] ?: return@flatMap emptyList()
            val patch = git("diff", "--no-color", "--no-ext-diff", "--no-textconv", "--no-renames", "--unified=0",
                versions.base, versions.head, "--", path)
            val matches = HUNK.findAll(patch).toList()
            if (matches.isEmpty()) return@flatMap emptyList()
            val file = Snapshot(path, blob(before), blob(after), versions)
            val locations = anchors.groupBy({ it.second }, { it.first }).mapNotNull { (source, ids) ->
                file.locate(source)?.let { it to ids }
            }
            val order = anchors.map { it.first }.distinct()
            matches.map { match ->
                val (_, old, removed, new, added) = match.groupValues
                val h = Hunk(old.toInt(), removed.toIntOrNull() ?: 1, new.toInt(), added.toIntOrNull() ?: 1)
                val hits = locations.filter { it.first.overlaps(h) }.flatMapTo(hashSetOf()) { it.second }
                Change(file, h, order.filter(hits::contains))
            }
        }
    }

    private companion object {
        val OBJECT_ID = Regex("[a-f0-9]{40}|[a-f0-9]{64}")
        val HUNK = Regex("""^@@ -(\d+)(?:,(\d+))? \+(\d+)(?:,(\d+))? @@""", RegexOption.MULTILINE)
    }
}
