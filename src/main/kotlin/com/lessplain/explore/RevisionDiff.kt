package com.lessplain.explore

import com.lessplain.model.*
import com.lessplain.storage.sha256
import java.nio.file.Path
import java.util.concurrent.TimeUnit

internal data class Versions(val base: String, val head: String) {
    val label get() = "${base.take(8)} → ${head.take(8)}"
}

internal data class Snapshot(val path: String, val before: String, val after: String, val versions: Versions) {
    val oldVersion by lazy { sha256(before) }
    val newVersion by lazy { sha256(after) }

    fun overlaps(hunk: Hunk, source: SourceAnchor): Boolean = source.path.replace('\\', '/') == path && with(hunk) {
        touches(old, removed, source, before, oldVersion) || touches(new, added, source, after, newVersion)
    }
}

internal data class Hunk(val old: Int, val removed: Int, val new: Int, val added: Int) {
    @JvmOverloads
    fun touches(
        start: Int, count: Int, anchor: SourceAnchor, content: String, version: String = sha256(content),
    ): Boolean {
        if (count == 0 || version != anchor.version.removePrefix("sha256:")) return false
        val offset = content.indexOf(anchor.text)
        if (offset < 0 || content.indexOf(anchor.text, offset + 1) >= 0) return false
        // 外围 context 只用于唯一定位，只有 focus 覆盖的源码行才归入当前问题。
        val begin = offset + (anchor.focusStart ?: 0)
        val end = offset + (anchor.focusEnd ?: anchor.text.length)
        if (end <= begin) return false
        val first = content.take(begin).count { it == '\n' } + 1
        val last = first + content.substring(begin, end - 1).count { it == '\n' }
        return start <= last && start + count > first
    }
}

internal data class Change(val file: Snapshot, val hunk: Hunk, val nodes: List<String>) {
    val location get() = "${file.path}:${if (hunk.added > 0) hunk.new else hunk.old}"
    val delta get() = "−${hunk.removed}  +${hunk.added}"
    val summary get() = listOf(
        file.before.lineSequence().drop((hunk.old - 1).coerceAtLeast(0)).take(hunk.removed),
        file.after.lineSequence().drop((hunk.new - 1).coerceAtLeast(0)).take(hunk.added),
    ).joinToString("  →  ") { lines -> lines.joinToString(" ") { it.trim() }.take(98).ifEmpty { "∅" } }
}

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

    fun resolve(ref: String): String {
        require(ref.matches(Regex("[a-zA-Z0-9_][a-zA-Z0-9_./~^-]{0,199}"))) { "请输入本地提交、分支或标签" }
        return git("rev-parse", "--verify", "--end-of-options", "$ref^{commit}").trim().also {
            require(it.matches(Regex("[a-f0-9]{40,64}"))) { "版本解析失败" }
        }
    }

    private val prefix by lazy { git("rev-parse", "--show-prefix").trimEnd() }

    fun contents(commit: String, path: String): String? {
        require(path.split('/', '\\').none { it == ".." || it.isBlank() || ':' in it } && '\u0000' !in path)
        if (git("ls-tree", "-z", commit, "--", path).isEmpty()) return null
        return git("cat-file", "blob", "$commit:$prefix$path").also { require('\u0000' !in it) { "不支持二进制文件" } }
    }

    fun compare(graph: UnderstandingGraph, base: String, head: String): List<Change> {
        val versions = Versions(resolve(base), resolve(head))
        val refs = graph.nodes.flatMap { n -> graph.evidenceFor(n).map { a -> n.id to a } }
            .groupBy { it.second.path.replace('\\', '/') }
        return refs.flatMap { (path, anchors) ->
            val patch = git("diff", "--no-ext-diff", "--no-textconv", "--no-renames", "--unified=0",
                versions.base, versions.head, "--", path)
            val matches = HUNK.findAll(patch).toList()
            if (matches.isEmpty()) return@flatMap emptyList()
            val file = Snapshot(path, contents(versions.base, path).orEmpty(), contents(versions.head, path).orEmpty(), versions)
            matches.map { match ->
                val (_, old, removed, new, added) = match.groupValues
                val h = Hunk(old.toInt(), removed.toIntOrNull() ?: 1, new.toInt(), added.toIntOrNull() ?: 1)
                Change(file, h, anchors.filter { (_, a) ->
                    file.overlaps(h, a)
                }.map { it.first }.distinct())
            }
        }
    }

    private companion object {
        val HUNK = Regex("""^@@ -(\d+)(?:,(\d+))? \+(\d+)(?:,(\d+))? @@""", RegexOption.MULTILINE)
    }
}

/** 仅同文件与锚点命中是互斥范围；未能核对版本的片段也留在前者中。 */
internal fun List<Change>.inScope(other: Boolean) = filter { it.nodes.isEmpty() == other }
