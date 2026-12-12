package com.lessplain.explore

import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.lessplain.ide.source.commitSourceDocuments
import com.lessplain.model.UnderstandingRecord
import com.lessplain.model.evidenceFor
import com.lessplain.storage.UnderstandingRepository
import com.lessplain.storage.sha256
import java.nio.file.Path

/** 审查按版本对与片段隔离。旧结果保留依赖的版本，不因再次打开自动变为已核验。 */
internal data class ReviewNote(
    val record: String,
    val revision: Int,
    val comparison: String,
    val kind: String,
    val detail: String,
    val versions: Map<String, String>,
    val caller: Caller?,
    val timestamp: Long,
) {
    fun valid(revision: Int, current: Map<String, String?>): Boolean =
        revision == this.revision && versions.all { (path, version) -> current[path] == version }
}

internal fun Change.key() = sha256(listOf(file.versions.base, file.versions.head, file.path, hunk).joinToString("\u0000"))

internal fun currentVersions(project: Project, paths: Set<String>): Map<String, String?> {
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

internal fun reviewNote(
    project: Project, record: UnderstandingRecord, change: Change, caller: Caller?,
    kind: String, detail: String, evidencePath: String?,
): ReviewNote {
    require(detail.isNotBlank() && detail.length <= 4096)
    val files = record.graph.nodes.filter { it.id in change.nodes }.flatMap(record.graph::evidenceFor)
        .mapTo(linkedSetOf()) { it.path }
    files.add(change.file.path)
    caller?.let { files += it.path }
    evidencePath?.let { files += it }
    val versions = currentVersions(project, files)
    require(versions[change.file.path] == sha256(change.file.after)) { "工作区与目标版本不同" }
    require(caller == null || versions[caller.path] == caller.version) { "调用方已变化，请重新查询" }
    val git = RevisionDiff(Path.of(requireNotNull(project.basePath)))
    for ((path, hash) in versions) {
        require(hash != null && git.contents(change.file.versions.head, path)?.let(::sha256) == hash) {
            "$path 与目标提交不一致或无法读取"
        }
    }
    return ReviewNote(record.id, record.revision, change.key(), kind, detail,
        versions.mapValues { requireNotNull(it.value) }, caller, System.currentTimeMillis())
}

internal fun UnderstandingRepository.saveReview(note: ReviewNote) = write { db ->
    db.prepareStatement("INSERT INTO review_notes(record_id, comparison, data) VALUES(?,?,?)").use {
        it.setString(1, note.record)
        it.setString(2, note.comparison)
        it.setString(3, gson.toJson(note))
        it.executeUpdate()
    }
}

internal fun UnderstandingRepository.reviews(id: String, change: Change): List<ReviewNote> = connect().use { db ->
    db.prepareStatement("SELECT data FROM review_notes WHERE record_id=? AND comparison=? ORDER BY rowid DESC").use {
        it.setString(1, id)
        it.setString(2, change.key())
        it.executeQuery().use { rows ->
            buildList { while (rows.next()) add(gson.fromJson(rows.getString(1), ReviewNote::class.java)) }
        }
    }
}
