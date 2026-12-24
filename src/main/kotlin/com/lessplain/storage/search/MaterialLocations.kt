package com.lessplain.storage.search

import com.lessplain.model.GraphCitation
import com.lessplain.storage.UnderstandingRepository

/** 分组标题只用于筛选。不同问题即使同名，也分别指向各自的版本与节点。 */
internal data class MaterialLocation(
    val citation: GraphCitation, val question: String, val role: String,
    val label: String, val path: String, val line: Int?, val symbol: String?, val secondary: Boolean,
) {
    val description = listOfNotNull(
        role, label, symbol, if (secondary) "依赖" else null, path + (line?.let { ":$it" } ?: ""),
        "$question · v${citation.revision}",
    ).joinToString("    ·    ")

    fun matches(group: String?, term: String) =
        (group == null || role == group) && description.contains(term.trim(), ignoreCase = true)
}

/** 只读索引列，不加载项目里全部问题的源码和问答。 */
internal fun UnderstandingRepository.locationsUnder(scope: String): List<MaterialLocation> = connect().use { db ->
    db.prepareStatement("""SELECT DISTINCT s.record_id,r.current_revision,s.node_id,
        COALESCE(v.display_title,v.question_text),s.role,s.label,s.path,s.start_line,s.symbol,s.secondary
        FROM source_lookup s JOIN records r ON r.id=s.record_id
        JOIN record_versions v ON v.record_id=r.id AND v.revision=r.current_revision
        WHERE s.node_id IS NOT NULL AND (?='' OR s.path=? OR instr(s.path,?)=1)
        ORDER BY s.role,s.secondary,s.path,s.start_line,s.record_id,s.node_id""").use { q ->
        q.setString(1, scope)
        q.setString(2, scope)
        q.setString(3, "$scope/")
        q.executeQuery().use { rows -> buildList {
            while (rows.next()) {
                val ref = GraphCitation(rows.getString(1), rows.getInt(2), rows.getString(3))
                add(MaterialLocation(ref, rows.getString(4), rows.getString(5) ?: "未分组",
                    rows.getString(6), rows.getString(7), rows.getInt(8).takeIf { !rows.wasNull() },
                    rows.getString(9), rows.getBoolean(10)))
            }
        } }
    }
}

/** 行号只用来缩小候选集合。返回给 Agent 前还要核对准确的引用偏移与依赖。 */
internal fun UnderstandingRepository.candidatesAt(path: String, version: String, line: Int): List<GraphCitation> =
    connect().use { db ->
        db.prepareStatement("""SELECT s.record_id,r.current_revision,s.node_id
            FROM source_lookup s JOIN records r ON r.id=s.record_id
            WHERE s.path=? AND s.version=? AND s.node_id IS NOT NULL AND
                (s.start_line IS NULL OR (s.start_line<=? AND s.end_line>=?))
            GROUP BY s.record_id,s.node_id
            ORDER BY MIN(s.start_line IS NULL),MIN(s.secondary),r.created_at DESC,s.record_id,s.node_id LIMIT 12""").use { q ->
            q.setString(1, path)
            q.setString(2, version)
            q.setInt(3, line)
            q.setInt(4, line)
            q.executeQuery().use { rows -> buildList {
                while (rows.next()) add(GraphCitation(rows.getString(1), rows.getInt(2), rows.getString(3)))
            } }
        }
    }

internal data class GraphReferenceTarget(val recordId: String, val nodeId: String? = null)
