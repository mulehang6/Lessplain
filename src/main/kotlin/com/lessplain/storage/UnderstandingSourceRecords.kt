package com.lessplain.storage

/** 反查只读取各活动记录的当前版本。 */
internal fun UnderstandingRepository.sourceRecords() = connect().use { db ->
    db.createStatement().use { statement ->
        statement.executeQuery(
            "SELECT v.data FROM records r JOIN record_versions v ON v.record_id=r.id AND v.revision=r.current_revision ORDER BY r.id",
        ).use { rows -> buildList { while (rows.next()) add(gson.readUnderstandingRecord(rows.getString(1))) } }
    }
}
