package com.lessplain.tutorial.catalog

import com.google.gson.Gson
import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.project.Project

/** 目录引用身份稳定，浏览状态独立于正文、目录组织和临时搜索结果保存。 */
internal data class TutorialCatalogViewState(
    val expanded: Set<String> = emptySet(),
    val selected: String? = null,
    val top: String? = null,
    val offset: Int = 0,
)

internal class TutorialCatalogSession(private val read: () -> String?, private val write: (String) -> Unit) {
    private val gson = Gson()
    var state: TutorialCatalogViewState = read()?.let { gson.fromJson(it, TutorialCatalogViewState::class.java) } ?: TutorialCatalogViewState()
        private set
    var search: String = ""

    constructor(project: Project) : this(
        { PropertiesComponent.getInstance(project).getValue("lessplain.tutorial.catalog.view") },
        { PropertiesComponent.getInstance(project).setValue("lessplain.tutorial.catalog.view", it) },
    )

    fun save(next: TutorialCatalogViewState) {
        if (state == next) return
        write(gson.toJson(next))
        state = next
    }
}
