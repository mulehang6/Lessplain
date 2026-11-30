package com.lessplain.tutorial.persistence

import kotlin.test.Test
import kotlin.test.assertEquals

class TutorialUnreadScopeTest {
    private val first = "<!-- lessplain:step first -->\n\n## 第一步\n\n![图](lessplain://diagram/delivery)"
    private val second = "<!-- lessplain:step second -->\n\n## 第二步\n\n示例"

    @Test fun `moving an unchanged step stays read and an edit marks only the changed step`() {
        assertEquals(TutorialUnreadScope(), tutorialUnreadEdit("$first\n\n$second", "$second\n\n$first"))
        assertEquals(TutorialUnreadScope(setOf("second")), tutorialUnreadEdit("$first\n\n$second", "$first\n\n${second}改动"))
        assertEquals(TutorialUnreadScope(removedStepIds = setOf("first")), tutorialUnreadEdit("$first\n\n$second", second))
    }

    @Test fun `resource scope uses actual Markdown references and leaves the other step read`() {
        val markdown = "$first\n\n$second\n\n`![源码示例](lessplain://diagram/delivery)`"
        assertEquals(TutorialUnreadScope(setOf("first")), tutorialUnreadResource(markdown, "diagram", "delivery"))
        assertEquals(TutorialUnreadScope(), tutorialUnreadResource(markdown, "diagram", "unknown"))
        assertEquals(TutorialUnreadScope(file = true), tutorialUnreadEdit("旧正文", "新正文"))
    }
}
