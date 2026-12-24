package com.lessplain.storage.records

import com.lessplain.model.UnderstandingInputException
import com.lessplain.model.UnderstandingRecord
import com.lessplain.model.requireInput
import com.lessplain.storage.UnderstandingRepository
import com.lessplain.storage.search.indexSources
import java.sql.Connection

/** 读取事务内的当前版本，修订时不另开连接获取第二份快照。 */
internal fun UnderstandingRepository.currentRecord(db: Connection, id: String): UnderstandingRecord =
    db.prepareStatement("""SELECT v.data FROM records r JOIN record_versions v
        ON v.record_id=r.id AND v.revision=r.current_revision WHERE r.id=?""").use { statement ->
        statement.setString(1, id)
        statement.executeQuery().use { rows ->
            if (!rows.next()) throw UnderstandingInputException("理解记录不存在")
            gson.readUnderstandingRecord(rows.getString(1))
        }
    }

/** 新建、改图和改标题共用一个写入口。标题保存在版本表，单独改标题无需重做源码索引。 */
internal fun UnderstandingRepository.saveVersion(
    db: Connection, record: UnderstandingRecord, previous: UnderstandingRecord? = null,
) {
    if (previous != null) {
        require(record.id == previous.id && record.revision == previous.revision + 1)
        db.prepareStatement("UPDATE records SET current_revision=? WHERE id=? AND current_revision=?").use { statement ->
            statement.setInt(1, record.revision)
            statement.setString(2, record.id)
            statement.setInt(3, previous.revision)
            requireInput(statement.executeUpdate() == 1, "理解记录版本已变化，请重新读取")
        }
    }
    db.prepareStatement("""INSERT INTO record_versions(
        record_id, revision, question_text, answer_text, data, display_title
    ) VALUES(?, ?, ?, ?, ?, ?)""").use { statement ->
        statement.setString(1, record.id)
        statement.setInt(2, record.revision)
        statement.setString(3, record.question)
        statement.setString(4, record.answer)
        statement.setString(5, gson.toJson(record))
        statement.setString(6, record.displayTitle)
        statement.executeUpdate()
    }
    if (previous?.graph !== record.graph) indexSources(db, record)
}

/** 对一页有限的候选使用同一个读取快照。缺失项由调用方略过，避免并发删除时丢弃整页。 */
internal fun UnderstandingRepository.currentRecords(ids: Collection<String>): Map<String, UnderstandingRecord> {
    if (ids.isEmpty()) return emptyMap()
    val unique = ids.distinct()
    val keys = unique.joinToString(",") { "?" }
    return connect().use { db ->
        db.prepareStatement("""SELECT v.data FROM records r JOIN record_versions v
            ON v.record_id=r.id AND v.revision=r.current_revision WHERE r.id IN ($keys)""").use { query ->
            unique.forEachIndexed { i, id -> query.setString(i + 1, id) }
            query.executeQuery().use { rows -> buildMap {
                while (rows.next()) {
                    val record = gson.readUnderstandingRecord(rows.getString(1))
                    put(record.id, record)
                }
            } }
        }
    }
}
