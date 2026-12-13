package com.lessplain.explore

import com.intellij.diff.contents.DocumentContent
import com.intellij.diff.util.DiffUserDataKeys
import com.intellij.diff.util.Side
import com.intellij.openapi.actionSystem.ActionUiKind
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DataContext
import com.lessplain.tutorial.TutorialMcpFixture
import kotlin.test.*
import org.junit.jupiter.api.Test

class NativeDiffTest {
    @Test fun adjacentUnrelatedChangesStayOutOfTheFragment() {
        val file = Snapshot("cart.kt", "wide\ncart\npriceA\ntax\nred", "narrow\ncart\npriceB\ntax\ngreen",
            Versions("one", "two"))
        val change = Change(file, Hunk(3, 1, 3, 1), listOf("fee"))
        assertEquals(DiffExcerpt("cart\npriceA\ntax\n", "cart\npriceB\ntax\n", 2, 2, 1), change.excerpt())
        val inserted = change.copy(file = file.copy(before = "", after = "new\n"), hunk = Hunk(0, 0, 1, 1))
        assertEquals(DiffExcerpt("", "new\n", 1, 1, 0), inserted.excerpt())
        val removed = change.copy(file = file.copy(before = "x\ny", after = "y"), hunk = Hunk(1, 1, 0, 0))
        assertEquals(DiffExcerpt("x\ny", "y", 1, 1, 0), removed.excerpt())
        val newline = change.copy(file = file.copy(before = "x", after = "x\n"), hunk = Hunk(1, 1, 1, 1))
        assertEquals("x\n", newline.excerpt().after)
    }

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
                back.actionPerformed(AnActionEvent.createEvent(
                    back, DataContext.EMPTY_CONTEXT, null, "LessplainTest", ActionUiKind.NONE, null,
                ))
                assertEquals("gate", destination)
                val removed = change.copy(hunk = Hunk(2, 1, 1, 0), file = file.copy(after = "rate"))
                val partial = nativeRequest(f.project, removed, emptyMap(), fragment = true) {}
                assertContains(partial.title.orEmpty(), "fee.txt:2")
                assertEquals(Side.LEFT, partial.getUserData(DiffUserDataKeys.SCROLL_TO_LINE)?.first)
                val deleted = nativeRequest(f.project, removed, emptyMap()) {}
                assertEquals(Side.LEFT, deleted.getUserData(DiffUserDataKeys.SCROLL_TO_LINE)?.first)
            }
        }
    }
}
