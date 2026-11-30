package com.lessplain.tutorial.persistence

import com.google.gson.Gson
import com.lessplain.tutorial.TutorialAnnotation
import com.lessplain.tutorial.TutorialReadingState
import com.lessplain.tutorial.TutorialRecord
import com.lessplain.tutorial.TutorialResourceState
import java.nio.file.Files
import java.nio.file.Path

internal data class TutorialDiskSnapshot(
    val record: TutorialRecord?,
    val resources: TutorialResourceState?,
    val annotations: List<TutorialAnnotation>,
    val receipts: Map<String, TutorialRecord>,
    val toolReceipts: Map<String, String>,
    val removedContexts: Set<String>?,
    val reading: TutorialReadingState?,
    val panelReading: TutorialReadingState?,
)

/** 依次恢复每份教程的原子快照，缺失时读旧版分散文件。 */
internal fun readTutorialDirectories(
    root: Path,
    gson: Gson,
    isDeleted: (String) -> Boolean,
    accept: (String, TutorialDiskSnapshot) -> Unit,
) {
    Files.list(root).use { paths ->
        paths.filter(Files::isDirectory).forEach { path ->
            val id = path.fileName.toString()
            if (!isDeleted(id)) accept(id, readTutorialSnapshot(path, gson))
        }
    }
}

private fun readTutorialSnapshot(path: Path, gson: Gson): TutorialDiskSnapshot {
    fun <T> read(name: String, type: Class<T>): T? =
        path.resolve(name).takeIf(Files::exists)?.let { gson.fromJson(Files.readString(it), type) }

    val content = read("content.json", TutorialContentState::class.java)
    return TutorialDiskSnapshot(
        record = content?.record ?: read("document.json", TutorialRecord::class.java),
        resources = content?.resources ?: read("resources.json", TutorialResourceState::class.java),
        annotations = content?.annotations
            ?: read("annotations.json", Array<TutorialAnnotation>::class.java)?.toList().orEmpty(),
        receipts = content?.receipts.orEmpty(),
        toolReceipts = content?.toolReceipts.orEmpty(),
        removedContexts = content?.removedContexts,
        reading = read("reading.json", TutorialReadingState::class.java),
        panelReading = read("reading-panel.json", TutorialReadingState::class.java),
    )
}
