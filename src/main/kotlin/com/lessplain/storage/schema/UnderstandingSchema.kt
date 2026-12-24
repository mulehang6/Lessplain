package com.lessplain.storage.schema

import com.lessplain.storage.search.backfillSources
import java.nio.file.Files
import java.nio.file.Path
import java.sql.Connection

private const val DATABASE_SCHEMA_VERSION = 9

/** 在独占写锁内备份并升级旧数据库，再提交已校验的表结构。 */
internal fun initializeUnderstandingSchema(databasePath: Path, connect: () -> Connection) {
    val existing = Files.exists(databasePath) && Files.size(databasePath) > 0
    connect().use { db ->
        val version = db.createStatement().use { statement ->
            statement.executeQuery("PRAGMA user_version").use { it.next(); it.getInt(1) }
        }
        if (version > DATABASE_SCHEMA_VERSION) throw IllegalStateException("数据库版本较新：$version")
        if (version == DATABASE_SCHEMA_VERSION) return
        if (existing) {
            val backup =
                databasePath.resolveSibling("understanding.db.before-v$version-${System.currentTimeMillis()}.bak")
            db.createStatement().use { statement ->
                statement.execute("VACUUM INTO '${backup.toAbsolutePath().toString().replace("'", "''")}'")
            }
        }
        db.autoCommit = false
        try {
            db.createStatement().use { statement ->
                // 仅移除可重建的反查表。业务表结构不完整时回滚，不尝试推断历史数据格式。
                statement.execute("DROP TABLE IF EXISTS source_lookup")
                understandingTables.forEach { statement.execute(it) }
                verifySchema(db)
                // 每张图的首版不可变。直接约束版本数据，免去额外映射表和删除同步。
                statement.execute("""CREATE UNIQUE INDEX IF NOT EXISTS idx_expansion_entry ON record_versions(
                    json_extract(data,'$.parentId'), json_extract(data,'$.expandFrom.kind'), json_extract(data,'$.expandFrom.id')
                ) WHERE revision=1 AND json_extract(data,'$.expandFrom') IS NOT NULL""")
                for (index in understandingIndexes) statement.execute("CREATE INDEX IF NOT EXISTS $index")
                if (existing) backfillSources(db)
                statement.execute("PRAGMA user_version=$DATABASE_SCHEMA_VERSION")
            }
            db.commit()
        } catch (failure: Exception) {
            db.rollback()
            throw failure
        }
    }
}

private fun verifySchema(db: Connection) {
    val expected = mapOf(
        "contexts" to setOf("token", "project_id", "data"),
        "questions" to setOf("id", "context_token", "owner_record_id", "text", "status", "data"),
        "records" to setOf("id", "parent_id", "current_revision", "created_at"),
        "record_versions" to setOf(
            "record_id",
            "revision",
            "question_text",
            "answer_text",
            "display_title",
            "data"
        ),
        "answers" to setOf("id", "question_id", "answer_text", "data"),
        "requests" to setOf("request_id", "operation", "payload_hash", "response"),
        "graph_inputs" to setOf("id", "kind", "data"),
        "source_lookup" to setOf("record_id", "node_id", "label", "path", "symbol", "fragment", "secondary",
            "ref_record", "ref_node", "role", "version", "start_line", "end_line"),
        "review_notes" to setOf("record_id", "comparison", "data"),
        "browse_state" to setOf("record_id", "data"),
    )
    expected.forEach { (table, columns) ->
        val actual = db.createStatement().use { statement ->
            statement.executeQuery("PRAGMA table_info($table)").use { rows ->
                buildSet { while (rows.next()) add(rows.getString("name")) }
            }
        }
        if (!actual.containsAll(columns)) throw IllegalStateException("数据库迁移失败：$table 结构不兼容")
    }
}
