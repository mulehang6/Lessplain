package com.lessplain.ui

import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.fileEditor.FileEditorManager
import com.lessplain.diagram.UnderstandingVirtualFile
import com.lessplain.diagram.editor.openExistingEditor
import com.lessplain.diagram.editor.openRecordInEditor
import com.lessplain.ide.canvas.PanelPage
import com.lessplain.ide.uiRead
import com.lessplain.model.BrowseState
import com.lessplain.model.GraphNode
import com.lessplain.model.SourceAnchor
import com.lessplain.model.UnderstandingGraph
import com.lessplain.storage.sha256
import com.lessplain.mcp.GraphMcpFixture
import kotlin.test.*
import org.junit.jupiter.api.Test

class OpenUnderstandingInEditorActionTest {
    @Test fun `opening a child and returning keeps only the destination graph tab`() {
        GraphMcpFixture("LessplainEditorReturn").use { fixture ->
            val service = fixture.graphs
            val graph = UnderstandingGraph(listOf(GraphNode("n", "步骤", "concept")), emptyList())
            val parent = service.core.present(4, "parent", "概览", graph, "root")
            val child = service.core.present(4, "child", "深入", graph, "expand",
                expandFrom = com.lessplain.model.ExpansionRef(parent.id, 1, "node", "n"))
            fixture.onEdt { uiRead {
                val project = fixture.project
                val manager = FileEditorManager.getInstance(project)
                val rootFile = service.editorFile(parent)
                val childFile = service.editorFile(child)
                openExistingEditor(project, rootFile)
                assertTrue(manager.isFileOpen(rootFile))
                openRecordInEditor(project, child, replace = rootFile)
                assertSame(rootFile, childFile.parentFile)
                assertTrue(manager.isFileOpen(childFile))
                assertFalse(manager.isFileOpen(rootFile))
                openExistingEditor(project, rootFile, replace = childFile)
                assertTrue(manager.isFileOpen(rootFile))
                assertFalse(manager.isFileOpen(childFile))
            } }
        }
    }

    @Test fun `title action uses panel record even with no global selection or another editor selection`() {
        GraphMcpFixture("LessplainOpenPanelRecord").use { fixture ->
            val text = "fun run(): Flow<Event> = TODO()"
            fixture.source(text)
            val graph = UnderstandingGraph(listOf(GraphNode("n", "节点", anchor = SourceAnchor("Flow.txt", null, text, sha256(text), 1))), emptyList())
            val panelRecord = fixture.graphs.core.present(4, "panel", "面板图", graph, "root")
            val other = fixture.graphs.core.present(4, "other", "其他编辑器图", graph, "root")
            fixture.onEdt { uiRead {
                val service = fixture.graphs
                service.storage.remember(panelRecord)
                service.panelRecordId = panelRecord.id; service.panelPage = PanelPage.CANVAS
                assertNull(service.activeRecordId)
                val action = OpenUnderstandingInEditorAction(fixture.project, service)
                val event = AnActionEvent.createEvent(action, SimpleDataContext.getProjectContext(fixture.project), null, "LessplainTest", com.intellij.openapi.actionSystem.ActionUiKind.NONE, null)
                action.update(event); assertTrue(event.presentation.isEnabled)
                service.storage.rememberBrowse(other.id, BrowseState(other.id))
                service.select(other, navigateSource = false)
                assertEquals(other.id, service.activeRecordId)
                action.actionPerformed(event)
                val files = FileEditorManager.getInstance(fixture.project).openFiles.filterIsInstance<UnderstandingVirtualFile>()
                assertTrue(files.any { it.recordId == panelRecord.id })
                assertFalse(files.any { it.recordId == other.id })
            } }
        }
    }
}
