package com.lessplain.ide.canvas

import com.intellij.ide.util.PropertiesComponent

internal enum class PanelPage {
    HISTORY, CANVAS, TUTORIALS, TUTORIAL;

    val isTutorial get() = this == TUTORIALS || this == TUTORIAL
}

/** 各区域记住自己的页面，焦点只决定标题栏操作和退出分屏时保留哪一侧。 */
internal class PanelDisplay(private val stateStore: PanelDisplayStateStore? = null) {
    private val restored = stateStore?.load()
    var activePage = PanelPage.HISTORY
        private set
    var graphPage = PanelPage.HISTORY
        private set
    var tutorialPage = PanelPage.TUTORIALS
        private set
    var split = restored?.split ?: false
        private set
    var splitRevision = 0L
        private set
    var splitProportion = restored?.proportion ?: 0.5f
        set(value) {
            field = validSplitProportion(value)
        }

    val showGraph get() = split || !activePage.isTutorial
    val showTutorial get() = split || activePage.isTutorial

    fun navigate(page: PanelPage, activate: Boolean = true) {
        if (page.isTutorial) tutorialPage = page else graphPage = page
        if (activate || activePage.isTutorial == page.isTutorial) activePage = page
    }

    fun focus(tutorial: Boolean) {
        if (split) activePage = if (tutorial) tutorialPage else graphPage
    }

    fun toggleSplit() {
        split = !split
        splitRevision++
        save()
    }

    fun ensureSplit() {
        if (!split) toggleSplit()
    }

    fun save() {
        stateStore?.save(PanelSplitState(split, splitProportion))
    }

    fun graphUnavailable() {
        graphPage = PanelPage.HISTORY
        if (!activePage.isTutorial) activePage = graphPage
    }

    fun tutorialUnavailable() {
        tutorialPage = PanelPage.TUTORIALS
        if (activePage.isTutorial) activePage = tutorialPage
    }
}

internal data class PanelSplitState(val split: Boolean, val proportion: Float)

/** 工具窗口的分屏开关与比例按项目保存。 */
internal class PanelDisplayStateStore(private val properties: PropertiesComponent) {
    fun load(): PanelSplitState {
        val fields = properties.getValue(KEY).orEmpty().split(',')
        return PanelSplitState(fields.firstOrNull() == "true", validSplitProportion(fields.getOrNull(1)?.toFloatOrNull()))
    }

    fun save(state: PanelSplitState) {
        properties.setValue(KEY, "${state.split},${state.proportion}")
    }

    companion object {
        private const val KEY = "lessplain.panel.display.v1"
    }
}

private fun validSplitProportion(value: Float?): Float =
    value?.takeIf(Float::isFinite)?.coerceIn(0.15f, 0.85f) ?: 0.5f
