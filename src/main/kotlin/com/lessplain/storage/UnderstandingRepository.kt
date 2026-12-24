package com.lessplain.storage

import com.google.gson.Gson
import com.lessplain.model.*
import com.lessplain.storage.questions.readActiveAnswers
import com.lessplain.storage.questions.readQuestion
import com.lessplain.storage.questions.readRecordQuestions
import com.lessplain.storage.records.currentRecord
import com.lessplain.storage.records.decodeBrowseState
import com.lessplain.storage.records.readUnderstandingRecord
import com.lessplain.storage.records.saveVersion
import com.lessplain.storage.records.validateContextOrigin
import com.lessplain.storage.records.validateExpansion
import com.lessplain.storage.records.validateRecordOrigin
import com.lessplain.storage.schema.initializeUnderstandingSchema
import com.lessplain.storage.search.validateCitations
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.sql.Connection
import java.util.*

/** 所有写入，包括请求去重，都在单个 SQLite 事务中完成。 */
class UnderstandingRepository(
    projectRoot: Path,
    internal val gson: Gson = Gson(),
) : AutoCloseable {
    val projectId: String = sha256(projectRoot.toAbsolutePath().normalize().toString().lowercase())
    val databasePath: Path = projectRoot.resolve(".idea/lessplain/understanding.db")
    private val lockChannel: FileChannel
    private val writerLock: FileLock?
    val readOnly: Boolean
    private val connections = RepositoryConnections(databasePath)

    init {
        Files.createDirectories(databasePath.parent)
        lockChannel = FileChannel.open(
            databasePath.parent.resolve("writer.lock"),
            StandardOpenOption.CREATE,
            StandardOpenOption.WRITE,
        )
        writerLock = try {
            lockChannel.tryLock()
        } catch (_: OverlappingFileLockException) {
            null
        }
        readOnly = writerLock == null
        try {
            if (readOnly) {
                if (!Files.exists(databasePath)) throw IllegalStateException("数据库不存在，无法以只读模式打开")
            } else {
                initializeUnderstandingSchema(databasePath, ::connect)
            }
        } catch (failure: Exception) {
            writerLock?.release()
            lockChannel.close()
            throw failure
        }
    }

    internal fun connect(): Connection = connections.open()

    internal fun <T> write(block: (Connection) -> T): T {
        if (readOnly) throw IllegalStateException("另一个 IDE 实例已打开此项目，当前实例只读")
        return connect().use { db ->
            // 在读取前取得写入权；避免并发请求基于旧快照升级事务而失败或丢写。
            db.createStatement().use { it.execute("BEGIN IMMEDIATE") }
            try {
                val result = block(db)
                db.createStatement().use { it.execute("COMMIT") }
                result
            } catch (failure: Exception) {
                runCatching { db.createStatement().use { it.execute("ROLLBACK") } }.exceptionOrNull()?.let(failure::addSuppressed)
                throw failure
            }
        }
    }

    fun putContext(context: UnderstandingContext) {
        if (context.projectId != projectId) throw UnderstandingInputException("上下文属于其他项目")
        write { db ->
            validateContextOrigin(db, context)
            db.prepareStatement("INSERT INTO contexts(token, project_id, data) VALUES(?, ?, ?)").use { statement ->
                statement.setString(1, context.token)
                statement.setString(2, projectId)
                statement.setString(3, gson.toJson(context))
                statement.executeUpdate()
            }
        }
    }

    fun getContext(token: String): UnderstandingContext = connect().use { db -> readContext(db, token) }

    internal fun readContext(db: Connection, token: String): UnderstandingContext =
        db.prepareStatement("SELECT project_id, data FROM contexts WHERE token=?").use { statement ->
            statement.setString(1, token)
            statement.executeQuery().use { rows ->
                if (!rows.next()) throw UnderstandingInputException("contextToken 不存在或已失效")
                if (rows.getString(1) != projectId) throw UnderstandingInputException("contextToken 属于其他项目")
                gson.fromJson(rows.getString(2), UnderstandingContext::class.java)
            }
        }

    fun saveQuestion(question: UnderstandingQuestion) {
        write { db -> insertQuestion(db, question) }
    }

    fun insertQuestion(db: Connection, question: UnderstandingQuestion) {
        val context = readContext(db, question.contextToken)
        com.lessplain.model.requireInput(question.ownerRecordId == context.recordId, "问题与冻结上下文的归属不一致")
        validateContextOrigin(db, context)
        db.prepareStatement("INSERT INTO questions(id, context_token, owner_record_id, text, status, data) VALUES(?, ?, ?, ?, ?, ?)")
            .use { statement ->
                statement.setString(1, question.id)
                statement.setString(2, question.contextToken)
                statement.setString(3, question.ownerRecordId)
                statement.setString(4, question.text)
                statement.setString(5, question.status)
                statement.setString(6, gson.toJson(question))
                statement.executeUpdate()
            }
    }

    fun getQuestion(id: String): UnderstandingQuestion = connect().use { readQuestion(it, id) }

    fun request(requestId: String, operation: String, payload: String, block: (Connection) -> String): String =
        requestPrepared(requestId, operation, payload, { Unit }) { db, _ -> block(db) }

    /** 注释成功回答后已删除，仍可从原响应还原当时用于请求哈希的来源。 */
    internal fun requestContextToken(requestId: String): String? = connect().use { db ->
        db.prepareStatement("SELECT response FROM requests WHERE request_id=? AND operation='present_understanding'")
            .use { statement ->
                statement.setString(1, requestId)
                statement.executeQuery().use { rows ->
                    if (!rows.next() || rows.getString(1) == DELETED_REQUEST_RESPONSE) null else
                        com.google.gson.JsonParser.parseString(rows.getString(1)).asJsonObject
                            .get("contextToken")?.takeUnless { it.isJsonNull }?.asString
                }
            }
    }

    /** 重放先于准备；源码读取在事务外完成，写入前再次查重。 */
    internal fun <T> requestPrepared(
        requestId: String,
        operation: String,
        payload: String,
        prepare: () -> T,
        block: (Connection, T) -> String,
    ): String {
        if (requestId.isBlank()) throw UnderstandingInputException("requestId 不能为空")
        val hash = sha256(payload)
        lookupRequest(requestId, operation, hash)?.let { return it }
        val prepared = try {
            prepare()
        } catch (cancelled: java.util.concurrent.CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            lookupRequest(requestId, operation, hash)?.let { return it }
            throw failure
        }
        return write { db ->
            db.lookupRequest(requestId, operation, hash)?.let { return@write it }
            val result = block(db, prepared)
            db.prepareStatement("INSERT INTO requests(request_id, operation, payload_hash, response) VALUES(?, ?, ?, ?)")
                .use { statement ->
                    statement.setString(1, requestId)
                    statement.setString(2, operation)
                    statement.setString(3, hash)
                    statement.setString(4, result)
                    statement.executeUpdate()
                }
            result
        }
    }

    /** 图工具的请求 ID 已包含完整原始参数的摘要，重放可先于可变引用的解析。 */
    internal fun replayGraphRequest(requestId: String): UnderstandingRecord? =
        lookupRequest(requestId, "present_understanding", hash = null)?.let(gson::readUnderstandingRecord)

    private fun lookupRequest(requestId: String, operation: String, hash: String?): String? =
        connect().use { it.lookupRequest(requestId, operation, hash) }

    private fun Connection.lookupRequest(requestId: String, operation: String, hash: String?): String? =
        prepareStatement("SELECT operation, payload_hash, response FROM requests WHERE request_id=?")
            .use { statement ->
                statement.setString(1, requestId)
                statement.executeQuery().use { rows ->
                    if (!rows.next()) {
                        null
                    } else {
                        if (rows.getString(1) != operation || hash != null && rows.getString(2) != hash) {
                            throw UnderstandingInputException("requestId 已用于不同内容")
                        }
                        val response = rows.getString(3)
                        if (response == DELETED_REQUEST_RESPONSE) throw UnderstandingInputException("该请求的记录已删除")
                        response
                    }
                }
            }
    fun insertRecord(db: Connection, record: UnderstandingRecord) {
        validateRecordOrigin(db, record)
        validateExpansion(db, record)
        validateCitations(db, record.graph)
        record.questionId?.let { id ->
            db.prepareStatement("SELECT text, status FROM questions WHERE id=?").use { statement ->
                statement.setString(1, id)
                statement.executeQuery().use { rows ->
                    if (!rows.next() || rows.getString(1) != record.question || rows.getString(2) != "pending") {
                        throw UnderstandingInputException("待答注释已修改或已回答，请重新读取")
                    }
                }
            }
        }
        db.prepareStatement("INSERT INTO records(id, parent_id, current_revision, created_at) VALUES(?, ?, ?, ?)")
            .use { statement ->
                statement.setString(1, record.id)
                statement.setString(2, record.parentId)
                statement.setInt(3, record.revision)
                statement.setLong(4, record.createdAt)
                statement.executeUpdate()
            }
        saveVersion(db, record)
        record.questionId?.let { id ->
            db.prepareStatement("DELETE FROM questions WHERE id=?").use { statement ->
                statement.setString(1, id)
                statement.executeUpdate()
            }
        }
    }

    fun insertAnswer(db: Connection, answer: UnderstandingAnswer) {
        db.prepareStatement("INSERT INTO answers(id, question_id, answer_text, data) VALUES(?, ?, ?, ?)")
            .use { statement ->
                statement.setString(1, answer.id)
                statement.setString(2, answer.questionId)
                statement.setString(3, answer.answer)
                statement.setString(4, gson.toJson(answer))
                statement.executeUpdate()
            }
        db.prepareStatement("UPDATE questions SET status='answered', data=json_set(data, '$.status', 'answered') WHERE id=?").use { statement ->
            statement.setString(1, answer.questionId)
            statement.executeUpdate()
        }
    }

    fun recordExists(id: String): Boolean = connect().use { db ->
        db.prepareStatement("SELECT 1 FROM records WHERE id=?").use { statement ->
            statement.setString(1, id)
            statement.executeQuery().use { it.next() }
        }
    }

    fun getRecord(id: String): UnderstandingRecord = connect().use { currentRecord(it, id) }

    fun recordForQuestion(questionId: String): UnderstandingRecord? = connect().use { db ->
        db.prepareStatement(
            "SELECT v.data FROM records r JOIN record_versions v " +
                    "ON v.record_id=r.id AND v.revision=r.current_revision " +
                    "WHERE json_extract(v.data, '$.questionId')=? ORDER BY r.created_at DESC LIMIT 1",
        ).use { statement ->
            statement.setString(1, questionId)
            statement.executeQuery().use { rows ->
                if (rows.next()) gson.readUnderstandingRecord(rows.getString(1)) else null
            }
        }
    }

    fun answersForQuestion(questionId: String): List<UnderstandingAnswer> =
        connect().use { readActiveAnswers(it, questionId) }

    fun questionsForRecord(recordId: String): List<UnderstandingQuestion> =
        connect().use { readRecordQuestions(it, recordId) }

    fun saveBrowseState(state: BrowseState) {
        val data = gson.toJson(state)
        write { db ->
            // 同一条语句检查记录存在性并写入，平移和缩放无需读取整张图。
            db.prepareStatement("INSERT INTO browse_state(record_id,data) SELECT id,? FROM records WHERE id=? " +
                "ON CONFLICT(record_id) DO UPDATE SET data=excluded.data")
                .use { statement ->
                    statement.setString(1, data)
                    statement.setString(2, state.recordId)
                    if (statement.executeUpdate() == 0) throw com.lessplain.model.UnderstandingInputException("理解记录不存在")
                }
        }
    }

    fun getBrowseState(recordId: String): BrowseState? = connect().use { db ->
        db.prepareStatement("SELECT data FROM browse_state WHERE record_id=?").use { statement ->
            statement.setString(1, recordId)
            statement.executeQuery().use { rows ->
                if (rows.next()) runCatching {
                    decodeBrowseState(com.google.gson.JsonParser.parseString(rows.getString(1)), recordId, gson)
                }.getOrNull() else null
            }
        }
    }

    @Synchronized
    override fun close() {
        if (connections.isClosed) return
        connections.close()
        writerLock?.release()
        lockChannel.close()
    }
}

internal fun newId(): String = UUID.randomUUID().toString()

internal fun sha256(value: String): String =
    HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8)))

internal const val DELETED_REQUEST_RESPONSE = "__deleted__"
