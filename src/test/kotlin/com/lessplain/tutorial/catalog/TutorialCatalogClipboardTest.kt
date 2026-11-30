package com.lessplain.tutorial.catalog

import com.lessplain.tutorial.TutorialContext
import com.lessplain.tutorial.TutorialMcpFixture
import com.lessplain.tutorial.TutorialResourceState
import kotlin.test.*
import org.junit.jupiter.api.Test

class TutorialCatalogClipboardTest {
    @Test fun `cut moves the same entry and copying a folder duplicates its tutorial`() {
        TutorialMcpFixture("TutorialClipboard").use { fixture ->
            val service = fixture.tutorials
            service.store.saveContext(TutorialContext("ctx_clipboard", "来路", emptyList()))
            val tutorial = service.create("ctx_clipboard", "说明", "独立正文", TutorialResourceState())
            fixture.onEdt {
                val folder = service.catalog.createFolder(null, "资料")
                val nested = service.catalog.createFolder(folder.id, "章节")
                val item = service.catalog.place(tutorial.id, tutorial.title, folder.id)
                val clipboard = service.catalogClipboard
                clipboard.put(item, cut = true)
                clipboard.paste(nested.id)
                assertEquals(nested.id, service.catalog.snapshot().single { it.id == item.id }.parentId)
                assertFalse(clipboard.canPaste(null))
                clipboard.put(folder, cut = false)
                assertFalse(clipboard.canPaste(nested.id))
                clipboard.paste(null)
                val copy = service.catalog.snapshot().single { it.title == "资料 副本" }
                val chapter = service.catalog.snapshot().single { it.parentId == copy.id }
                val copiedItem = service.catalog.snapshot().single { it.parentId == chapter.id }
                assertNotEquals(tutorial.id, copiedItem.tutorialId)
                val copiedTutorial = service.store.record(requireNotNull(copiedItem.tutorialId))
                assertEquals(tutorial.markdown, copiedTutorial.markdown)
                assertNotEquals(tutorial.contextId, copiedTutorial.contextId)
                assertEquals(tutorial.contextId, service.store.record(tutorial.id).contextId)
            }
        }
    }
}
