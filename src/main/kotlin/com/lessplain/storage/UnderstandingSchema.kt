package com.lessplain.storage

import java.nio.file.Files
import java.nio.file.Path
import java.sql.Connection

private const val DATABASE_SCHEMA_VERSION = 6

/** 在独占写锁内备份并升级旧数据库，再提交已校验的表结构。 */
internal fun migrateUnderstandingSchema(databasePath: Path, connect: () -> Connection) {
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
                statement.execute("CREATE TABLE IF NOT EXISTS contexts (token TEXT PRIMARY KEY, project_id TEXT NOT NULL, data TEXT NOT NULL)")
                statement.execute("CREATE TABLE IF NOT EXISTS questions (id TEXT PRIMARY KEY, context_token TEXT NOT NULL REFERENCES contexts(token), owner_record_id TEXT, text TEXT NOT NULL, status TEXT NOT NULL, data TEXT NOT NULL)")
                statement.execute("CREATE TABLE IF NOT EXISTS records (id TEXT PRIMARY KEY, parent_id TEXT, current_revision INTEGER NOT NULL, created_at INTEGER NOT NULL)")
                statement.execute("CREATE TABLE IF NOT EXISTS record_versions (record_id TEXT NOT NULL REFERENCES records(id), revision INTEGER NOT NULL, question_text TEXT NOT NULL, answer_text TEXT NOT NULL, data TEXT NOT NULL, PRIMARY KEY(record_id, revision))")
                statement.execute("CREATE TABLE IF NOT EXISTS answers (id TEXT PRIMARY KEY, question_id TEXT NOT NULL REFERENCES questions(id), answer_text TEXT NOT NULL, data TEXT NOT NULL)")
                statement.execute("CREATE TABLE IF NOT EXISTS requests (request_id TEXT PRIMARY KEY, operation TEXT NOT NULL, payload_hash TEXT NOT NULL, response TEXT NOT NULL)")
                statement.execute("CREATE TABLE IF NOT EXISTS browse_state (record_id TEXT PRIMARY KEY REFERENCES records(id), data TEXT NOT NULL)")
                statement.execute("CREATE INDEX IF NOT EXISTS idx_records_created ON records(created_at DESC)")
                statement.execute("CREATE INDEX IF NOT EXISTS idx_answers_question ON answers(question_id)")
                if (version < 2) statement.execute("ALTER TABLE record_versions ADD COLUMN display_title TEXT")
                statement.execute(
                    "CREATE TABLE IF NOT EXISTS material_references (" +
                        "graph_id TEXT NOT NULL REFERENCES records(id) ON DELETE CASCADE, node_id TEXT NOT NULL, " +
                        "tutorial_kind TEXT NOT NULL, tutorial_id TEXT NOT NULL, step_id TEXT NOT NULL, " +
                        "PRIMARY KEY(graph_id, node_id, tutorial_kind, tutorial_id, step_id))",
                )
                statement.execute("CREATE INDEX IF NOT EXISTS idx_material_references_tutorial ON material_references(tutorial_kind, tutorial_id, step_id)")
                statement.execute("CREATE TABLE IF NOT EXISTS review_notes (" +
                    "record_id TEXT NOT NULL REFERENCES records(id) ON DELETE CASCADE, " +
                    "comparison TEXT NOT NULL, data TEXT NOT NULL)")
                statement.execute("CREATE INDEX IF NOT EXISTS review_scope ON review_notes(record_id, comparison)")
                // 只重建可派生的活动版本索引。迁移失败时同一事务恢复旧表。
                if (version == 5) statement.execute("DROP TABLE IF EXISTS source_lookup")
                createSourceLookup(db)
                verifySchema(db)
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
        "material_references" to setOf("graph_id", "node_id", "tutorial_kind", "tutorial_id", "step_id"),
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
