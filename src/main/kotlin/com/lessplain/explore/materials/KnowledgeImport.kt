package com.lessplain.explore.materials

import com.google.gson.JsonParser
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.lessplain.explore.changes.RevisionDiff
import com.lessplain.ide.source.anchor.commitSourceDocuments
import com.lessplain.model.*
import com.lessplain.storage.sha256
import java.nio.file.Path

/** UA 的 filePath + lineRange 仅为候选；按提交、工作树、片段唯一性逐层筛选，不导入未验证的边。 */
internal data class ImportedNode(val name: String, val anchor: SourceAnchor, val commit: String, val externalId: String)

internal fun importCandidates(
    json: String, git: RevisionDiff, current: (Set<String>) -> Map<String, String?>,
): List<ImportedNode> {
    val ua = JsonParser.parseString(json).asJsonObject
    val commit = ua.getAsJsonObject("project").get("gitCommitHash")?.asString.orEmpty()
    require(commit.matches(Regex("[a-fA-F0-9]{7,64}"))) { "缺少 UA project.gitCommitHash" }
    val revision = git.resolve(commit)
    val nodes = ua.getAsJsonArray("nodes").map { it.asJsonObject }
        .filter { it.has("filePath") && it.has("lineRange") }
    val paths = nodes.mapTo(linkedSetOf()) { it["filePath"].asString }
    paths.forEach { SourceAnchor(it, null, "probe", revision).validate() }
    val versions = current(paths)
    return nodes.groupBy { it["filePath"].asString }.flatMap { (path, items) ->
        val version = versions[path] ?: return@flatMap emptyList()
        val text = git.contents(revision, path)?.takeIf { sha256(it) == version } ?: return@flatMap emptyList()
        val lines = text.lines()
        items.mapNotNull { n ->
            val range = n.getAsJsonArray("lineRange")
            if (range.size() != 2) return@mapNotNull null
            val first = range[0].asInt
            val last = range[1].asInt
            if (first !in 1..lines.size || last !in first..lines.size) return@mapNotNull null
            val excerpt = lines.subList(first - 1, last).joinToString("\n")
            if (excerpt.isBlank() || text.indexOf(excerpt) != text.lastIndexOf(excerpt)) return@mapNotNull null
            ImportedNode(n["name"].asString, SourceAnchor(path, null, excerpt, version, first), revision, n["id"].asString)
        }
    }
}

internal fun loadUA(project: Project, text: String) =
    importCandidates(text, RevisionDiff(Path.of(requireNotNull(project.basePath)))) { currentVersions(project, it) }

private fun currentVersions(project: Project, paths: Set<String>): Map<String, String?> {
    val root = Path.of(requireNotNull(project.basePath)).toRealPath()
    val files = paths.associateWith { relative ->
        val path = root.resolve(relative).normalize()
        val actual = try { path.toRealPath() } catch (_: java.io.IOException) { null }
        actual?.takeIf { path.startsWith(root) && it.startsWith(root) }
    }
    return commitSourceDocuments(project) {
        files.mapValues { (_, path) ->
            path?.let { LocalFileSystem.getInstance().findFileByNioFile(it) }
                ?.let { FileDocumentManager.getInstance().getDocument(it) }?.text?.let(::sha256)
        }
    }
}
