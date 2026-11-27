package com.lessplain.ide

internal enum class PanelPage {
    HISTORY, CANVAS, TUTORIALS, TUTORIAL;

    val isTutorial get() = this == TUTORIALS || this == TUTORIAL
}

/** 各区域记住自己的页面，焦点只决定标题栏操作和退出分屏时保留哪一侧。 */
internal class PanelDisplay {
    var activePage = PanelPage.HISTORY
        private set
    var graphPage = PanelPage.HISTORY
        private set
    var tutorialPage = PanelPage.TUTORIALS
        private set
    var split = false
        private set
    var splitProportion = 0.5f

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
