package com.lessplain.explore.changes

import com.lessplain.mcp.GraphMcpFixture
import javax.swing.JLabel
import javax.swing.JList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RevisionPickerTest {
    @Test fun `native selector distinguishes tags handles cancellation and keeps the full revision`() {
        GraphMcpFixture("RevisionPicker").use { fixture ->
            fixture.onEdt {
                val options = listOf(RevisionChoice("HEAD", "当前提交"),
                    RevisionChoice("refs/heads/test", "本地分支"), RevisionChoice("refs/tags/test", "标签"))
                var input: String? = null
                val picker = RevisionPicker("基准版本", "HEAD", options) { input }
                val field = picker.component
                field.selectedIndex = 1
                assertEquals("refs/heads/test", picker.ref)
                field.selectedIndex = 2
                assertEquals("refs/tags/test", picker.ref)
                field.selectedIndex = 3
                assertEquals(2, field.selectedIndex)
                input = "  HEAD~3  "
                field.selectedIndex = 3
                assertEquals("HEAD~3", picker.ref)
                assertTrue(field.accessibleContext.accessibleName.contains("HEAD~3"))
                val row = RevisionRenderer()
                val list = JList(options.toTypedArray())
                row.getListCellRendererComponent(list, options[1], 1, false, false)
                val labels = row.components.filterIsInstance<JLabel>()
                assertEquals(listOf("test", "本地分支"), labels.map { it.text })
                row.getListCellRendererComponent(list, options[1], -1, false, false)
                assertFalse(labels.last().isVisible)
            }
        }
    }
}
