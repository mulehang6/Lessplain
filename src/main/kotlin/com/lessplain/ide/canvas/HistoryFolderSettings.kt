package com.lessplain.ide.canvas

import com.google.gson.Gson
import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.project.Project

/** 只持久化用户主动分配的图 ID。归档不修改图的标题、版本或父子关系。 */
internal class HistoryFolderSettings(project: Project) {
    private val properties = PropertiesComponent.getInstance(project)
    private val key = "Lessplain.History.Folders"
    private data class Saved(val entries: Map<String, String>)
    private val gson = Gson()
    var entries: Map<String, String> = runCatching {
        properties.getValue(key)?.let { gson.fromJson(it, Saved::class.java)?.entries }
    }.getOrNull().orEmpty()
        private set

    fun assign(ids: Set<String>, folder: String?) {
        val next = if (folder == null) entries - ids else entries + ids.associateWith { folder }
        if (entries == next) return
        entries = next
        properties.setValue(key, if (next.isEmpty()) null else gson.toJson(Saved(next)))
    }
}
