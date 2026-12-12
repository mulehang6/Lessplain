package com.lessplain.explore

import com.intellij.diff.contents.DocumentContent
import com.intellij.diff.util.DiffUserDataKeys
import com.intellij.diff.util.Side
import com.intellij.openapi.actionSystem.ActionPlaces
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DataContext
import com.lessplain.tutorial.TutorialMcpFixture
import kotlin.test.*
import org.junit.jupiter.api.Test

class NativeDiffTest {
    @Test fun pinnedTextLineAndReturnTarget() {
        TutorialMcpFixture("NativeDiffTarget").use { f ->
            val file = Snapshot("fee.txt", "rate\nfull", "rate\nsale", Versions("before", "after"))
            val change = Change(file, Hunk(2, 1, 2, 1), listOf("gate"))
            f.onEdt {
                var destination = ""
                val request = nativeRequest(f.project, change, mapOf("gate" to "门槛")) { destination = it }
                assertEquals(listOf(file.before, file.after), request.contents.map { (it as DocumentContent).document.text })
                assertEquals(listOf("before", "after"), request.contentTitles)
                val position = assertNotNull(request.getUserData(DiffUserDataKeys.SCROLL_TO_LINE))
                assertEquals(Side.RIGHT, position.first)
                assertEquals(1, position.second)
                val back = assertNotNull(request.getUserData(DiffUserDataKeys.CONTEXT_ACTIONS)).single()
                back.actionPerformed(AnActionEvent.createFromAnAction(back, null, ActionPlaces.UNKNOWN, DataContext.EMPTY_CONTEXT))
                assertEquals("gate", destination)
                val removed = change.copy(hunk = Hunk(2, 1, 1, 0), file = file.copy(after = "rate"))
                val deleted = nativeRequest(f.project, removed, emptyMap()) {}
                assertEquals(Side.LEFT, deleted.getUserData(DiffUserDataKeys.SCROLL_TO_LINE)?.first)
            }
        }
    }
}
