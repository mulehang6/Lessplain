package com.lessplain.storage

import com.google.gson.Gson
import com.lessplain.model.*
import java.sql.Connection

/** 可重建的反查表。只存当前版本的定位键，不复制源码、问答或模型生成的摘要。 */
internal fun createSourceLookup(db: Connection) {
    db.createStatement().use { s ->
        s.execute("""CREATE TABLE source_lookup (
            record_id TEXT NOT NULL REFERENCES records(id) ON DELETE CASCADE,
            node_id TEXT, label TEXT NOT NULL, path TEXT NOT NULL, symbol TEXT,
            fragment TEXT NOT NULL, secondary INTEGER NOT NULL, ref_record TEXT, ref_node TEXT,
            role TEXT, version TEXT NOT NULL, start_line INTEGER, end_line INTEGER)""")
        s.execute("CREATE INDEX source_record ON source_lookup(record_id)")
        s.execute("CREATE INDEX source_path ON source_lookup(path,fragment)")
        s.execute("CREATE INDEX source_location ON source_lookup(path,version,start_line,end_line)")
        s.execute("CREATE INDEX source_reference ON source_lookup(ref_record,ref_node)")
        val gson = Gson()
        // 升级时只遍历一次活动版本，不展开历史版本和教程正文。
        s.executeQuery("""SELECT v.data FROM records r JOIN record_versions v
            ON v.record_id=r.id AND v.revision=r.current_revision""").use { rows ->
            while (rows.next()) indexSources(db, gson.readUnderstandingRecord(rows.getString(1)))
        }
    }
}

// 相同上下文只是候选。旧版本必须仍能被找回，再由 inspectMaterial 单独核对版本和依赖。
private fun SourceAnchor.fragmentKey() =
    sha256(listOf(focusStart ?: 0, focusEnd ?: text.length, text).joinToString("|"))

internal fun indexSources(db: Connection, record: UnderstandingRecord) {
    db.prepareStatement("DELETE FROM source_lookup WHERE record_id=?").use {
        it.setString(1, record.id)
        it.executeUpdate()
    }
    val roles = record.graph.clusters.flatMap { cluster ->
        val path = (cluster.parents.orEmpty() + cluster.title).joinToString(" › ")
        cluster.nodeIds.map { it to path }
    }.toMap()
    db.prepareStatement("""INSERT INTO source_lookup(record_id,node_id,label,path,symbol,fragment,secondary,
        ref_record,ref_node,role,version,start_line,end_line) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)""").use { statement ->
        fun add(node: GraphNode?, anchor: SourceAnchor, secondary: Boolean) {
            statement.setString(1, record.id)
            statement.setString(2, node?.id)
            statement.setString(3, node?.label.orEmpty())
            statement.setString(4, anchor.path.replace('\\', '/'))
            statement.setString(5, anchor.symbol)
            statement.setString(6, anchor.fragmentKey())
            statement.setInt(7, if (secondary) 1 else 0)
            statement.setString(8, node?.citation?.recordId)
            statement.setString(9, node?.citation?.nodeId)
            statement.setString(10, node?.let { roles[it.id] })
            statement.setString(11, anchor.version.removePrefix("sha256:"))
            val begin = (anchor.focusStart ?: 0).coerceIn(0, anchor.text.length)
            val end = (anchor.focusEnd ?: anchor.text.length).coerceIn(begin, anchor.text.length)
            val startLine = anchor.lineHint?.plus(anchor.text.take(begin).count { it == '\n' })
            val extra = anchor.text.substring(begin, end).removeSuffix("\n").count { it == '\n' }
            statement.setObject(12, startLine)
            statement.setObject(13, startLine?.plus(extra))
            statement.addBatch()
        }
        val graph = record.graph
        val referenced = graph.nodes.flatMapTo(hashSetOf()) { it.evidenceIds }
        graph.nodes.forEach { n -> graph.evidenceFor(n).forEachIndexed { i, a -> add(n, a, i != 0) } }
        graph.evidence.filterNot { it.id in referenced }.forEach { item ->
            (listOf(item.anchor) + item.dependencies).forEach { add(null, it, true) }
        }
        statement.executeBatch()
    }
}

internal const val MATCH_PAGE = 8
internal data class SourceMatch(val id: String, val revision: Int, val node: String, val reason: String)

/** 默认只查明确的结构关系。文字查询必须由读者发起，不能变成语义相关性判断。 */
internal fun UnderstandingRepository.sourceMatches(
    recordId: String, nodeId: String?, source: SourceAnchor?, broad: Boolean, query: String = "", offset: Int = 0,
): List<SourceMatch> = connect().use { db ->
    val fragment = source?.fragmentKey()
    val path = source?.path?.replace('\\', '/')
    val keyword = containsLikePattern(query.trim())
    val scope = if (broad) """(s.label LIKE ? ESCAPE '!' OR s.path LIKE ? ESCAPE '!'
        OR s.symbol LIKE ? ESCAPE '!' OR v.question_text LIKE ? ESCAPE '!' OR v.display_title LIKE ? ESCAPE '!')"""
    else """((s.path=? AND (s.fragment=? OR s.symbol=?)) OR (s.ref_record=? AND s.ref_node=?)
        OR (s.record_id=? AND s.node_id=?))"""
    val sql = """SELECT s.record_id,r.current_revision,s.node_id,MIN(CASE
        WHEN s.record_id=? AND s.node_id=? THEN 0
        WHEN s.ref_record=? AND s.ref_node=? THEN 1
        WHEN s.path=? AND s.fragment=? THEN 2+s.secondary
        WHEN s.path=? AND s.symbol=? THEN 4
        WHEN s.path=? THEN 5 ELSE 6 END) AS priority
        FROM source_lookup s JOIN records r ON s.record_id=r.id
        JOIN record_versions v ON v.record_id=r.id AND v.revision=r.current_revision
        WHERE s.node_id IS NOT NULL AND $scope
        GROUP BY s.record_id,s.node_id ORDER BY priority,r.created_at DESC,s.record_id,s.node_id LIMIT ? OFFSET ?"""
    db.prepareStatement(sql).use { stmt ->
        val args = listOf(recordId, nodeId, recordId, nodeId, path, fragment, path, source?.symbol, path) +
            if (broad) List(5) { keyword } else listOf(path, fragment, source?.symbol, recordId, nodeId, recordId, nodeId)
        args.forEachIndexed { i, a -> stmt.setString(i + 1, a) }
        stmt.setInt(args.size + 1, MATCH_PAGE + 1)
        stmt.setInt(args.size + 2, offset)
        val reasons = listOf("当前节点", "引用此处", "相同片段", "依赖此处", "同名符号", "仅同文件", "项目材料")
        stmt.executeQuery().use { rows -> buildList {
            while (rows.next()) add(SourceMatch(rows.getString(1), rows.getInt(2), rows.getString(3), reasons[rows.getInt(4)]))
        } }
    }
}

/** 仅反序列化命中文件的图。编辑器同时打开多个文件时同一张图只解析一次。 */
@JvmOverloads
internal fun UnderstandingRepository.sourceRecords(
    paths: Set<String>, versions: Set<String> = emptySet(),
): List<UnderstandingRecord> {
    if (paths.isEmpty()) return emptyList()
    return connect().use { db ->
        val hashes = if (versions.isEmpty()) "" else " AND version IN (${versions.joinToString(",") { "?" }})"
        val sql = """SELECT v.data FROM records r JOIN record_versions v ON v.record_id=r.id AND v.revision=r.current_revision
            WHERE r.id IN (SELECT record_id FROM source_lookup WHERE path IN (${paths.joinToString(",") { "?" }})$hashes) ORDER BY r.id"""
        db.prepareStatement(sql).use { stmt ->
            paths.forEachIndexed { i, path -> stmt.setString(i + 1, path.replace('\\', '/')) }
            versions.forEachIndexed { i, version -> stmt.setString(paths.size + i + 1, version) }
            stmt.executeQuery().use { rows -> buildList { while (rows.next()) add(gson.readUnderstandingRecord(rows.getString(1))) } }
        }
    }
}

internal data class MaterialSummary(val id: String, val revision: Int, val title: String, val labels: String, val count: Int)

internal fun UnderstandingRepository.materialsUnder(scope: String): List<MaterialSummary> = connect().use { db ->
    db.prepareStatement("""SELECT r.id,r.current_revision,COALESCE(v.display_title,v.question_text),
        group_concat(DISTINCT s.label || ' ' || s.path),count(DISTINCT s.node_id)
        FROM source_lookup s JOIN records r ON r.id=s.record_id
        JOIN record_versions v ON v.record_id=r.id AND v.revision=r.current_revision
        WHERE s.node_id IS NOT NULL AND (?='' OR s.path=? OR instr(s.path,?)=1)
        GROUP BY r.id ORDER BY r.created_at DESC,r.id""").use { q ->
        q.setString(1, scope)
        q.setString(2, scope)
        q.setString(3, "$scope/")
        q.executeQuery().use { rows -> buildList {
            while (rows.next()) add(MaterialSummary(rows.getString(1), rows.getInt(2), rows.getString(3),
                rows.getString(4), rows.getInt(5)))
        } }
    }
}
