package com.lessplain.explore.changes

import java.nio.file.Path
import java.util.concurrent.TimeUnit

/** 只读本地 Git。按完整提交 ID 和字面路径读取语义 Diff 及导入所用的文件。 */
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
            require(bytes.size <= 4_000_000) { "单文件过大" }
            require(proc.waitFor(10, TimeUnit.SECONDS) && proc.exitValue() == 0) {
                "无法读取 Git 版本 · " + bytes.decodeToString().take(160)
            }
            return bytes.decodeToString(throwOnInvalidSequence = true).replace("\r\n", "\n")
        } finally {
            if (proc.isAlive) proc.destroyForcibly()
        }
    }

    /** 排除插件自身的数据库，避免首次建图就把工作区误判为有修改。 */
    fun dirty(): Boolean = git("status", "--porcelain=v1", "-z", "--untracked-files=all", "--", ".")
        .splitToSequence(0.toChar()).any { it.length > 3 && !it.substring(3).startsWith(prefix + ".idea/lessplain/") }

    fun isFullCommit(id: String): Boolean = id.matches(OBJECT_ID) && resolve(id) == id

    fun resolve(ref: String): String {
        require(ref == "HEAD" || ref.matches(Regex("[a-fA-F0-9]{7,64}"))) { "需要本地提交 ID" }
        return git("rev-parse", "--verify", "--end-of-options", "$ref^{commit}").trim().also {
            require(it.matches(OBJECT_ID)) { "版本解析失败" }
        }
    }

    private val prefix by lazy { git("rev-parse", "--show-prefix").trimEnd() }

    fun contents(commit: String, path: String): String? {
        require(commit.matches(OBJECT_ID)) { "需要完整提交 ID" }
        checkPath(path)
        if (git("ls-tree", "-z", commit, "--", path).isEmpty()) return null
        return git("cat-file", "blob", "$commit:$prefix$path").also {
            require('\u0000' !in it) { "不支持二进制文件" }
        }
    }

    private fun checkPath(path: String) {
        require(path.split('/', '\\').none { it == ".." || it.isBlank() || ':' in it } && '\u0000' !in path)
    }

    private companion object {
        val OBJECT_ID = Regex("[a-f0-9]{40}|[a-f0-9]{64}")
    }
}
