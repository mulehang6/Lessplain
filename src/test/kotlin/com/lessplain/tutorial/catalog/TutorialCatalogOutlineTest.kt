package com.lessplain.tutorial.catalog

import com.lessplain.ide.uiRead
import com.lessplain.tutorial.TutorialAnnotation
import com.lessplain.tutorial.TutorialContext
import com.lessplain.tutorial.TutorialDisplayMode
import com.lessplain.tutorial.TutorialMcpFixture
import com.lessplain.tutorial.TutorialResourceState
import javax.swing.tree.DefaultMutableTreeNode
import javax.swing.tree.TreePath
import kotlin.test.*
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Test

class TutorialCatalogOutlineTest {
    @Test fun `tutorial file expands into steps and nested questions without opening a detail page`() {
        TutorialMcpFixture("CatalogOutline").use { fixture ->
            val source = fixture.source()["sourceId"]!!.jsonPrimitive.content
            fixture.tutorials.store.saveContext(TutorialContext("ctx_outline", "目录结构", listOf(source)))
            val markdown = "<!-- lessplain:step one source=$source -->\n\n## 第一处\n\n解释。\n\n<!-- lessplain:step two source=$source -->\n\n## 第二处\n\n再解释。"
            val record = fixture.tutorials.create("ctx_outline", "教材", markdown, TutorialResourceState())
            fixture.tutorials.catalog.placeNew(record.id, record.title, listOf("课程"))
            fixture.tutorials.store.createAnnotation(TutorialAnnotation("q_outline", record.id, "question", 0, 1, "引文",
                text = "为什么", status = "answered", answer = "回答", stepId = "one", stepSourceId = source))
            fixture.tutorials.store.createAnnotation(TutorialAnnotation("q_child", record.id, "question", 0, 1, "引文",
                text = "然后呢", status = "pending", parentId = "q_outline", stepId = "one", stepSourceId = source))
            fixture.onEdt { uiRead {
                var opened = 0
                val host = com.lessplain.ui.UnderstandingPanel(fixture.graphs)
                val panel = TutorialCatalogTree(fixture.tutorials) { opened++ }
                try {
                    panel.refresh(fixture.tutorials.store.list())
                    val folder = (panel.tree.model.root as DefaultMutableTreeNode).getChildAt(0) as DefaultMutableTreeNode
                    val file = folder.getChildAt(0) as DefaultMutableTreeNode
                    assertEquals("教材", file.toString())
                    assertEquals(2, file.childCount)
                    val step = file.getChildAt(0) as DefaultMutableTreeNode
                    assertEquals("第一处", step.toString())
                    val question = step.getChildAt(0) as DefaultMutableTreeNode
                    assertEquals("为什么", question.toString())
                    assertContains(question.getChildAt(0).toString(), "待回答")
                    panel.tree.expandPath(TreePath(file.path))
                    panel.tree.setSize(600, 500)
                    val path = TreePath(step.path)
                    panel.tree.selectionPath = path
                    val bounds = panel.tree.getPathBounds(path)!!
                    panel.tree.dispatchEvent(java.awt.event.MouseEvent(panel.tree, java.awt.event.MouseEvent.MOUSE_CLICKED,
                        0, 0, bounds.x + 5, bounds.y + 5, 1, false, java.awt.event.MouseEvent.BUTTON1))
                    assertEquals(0, opened)
                    val bubble = assertNotNull(fixture.tutorials.sourceBubble)
                    assertContains(bubble.preview.text, "解释")
                    val reader = assertNotNull(fixture.tutorials.activeStepReader)
                    val firstStep = assertNotNull(reader.current)
                    reader.prepare()
                    assertSame(firstStep, reader.current)
                    fixture.tutorials.store.createAnnotation(TutorialAnnotation("q_added", record.id, "question", 0, 1, "引文",
                        text = "新问题", status = "answered", answer = "新回答", stepId = "two", stepSourceId = source))
                    reader.prepare()
                    assertNotNull(reader.find("answer:q_added"))
                    reader.move(1)
                    assertEquals("为什么", panel.tree.selectionPath.lastPathComponent.toString())
                    assertTrue(fixture.tutorials.catalogSession.state.selected!!.endsWith("/step/answer:q_outline"))
                    assertEquals(markdown, fixture.tutorials.document(record.id).text)
                    panel.openSelection()
                    assertEquals(1, opened)
                    val detail = assertNotNull(host.tutorialPanel).view
                    assertEquals(TutorialDisplayMode.PREVIEW, detail.mode)
                    assertContains(detail.preview.text, "回答")
                    detail.refresh()
                    assertContains(detail.preview.text, "回答")
                } finally { panel.close(); com.intellij.openapi.util.Disposer.dispose(host) }
                assertNull(fixture.tutorials.sourceBubble)
            } }
        }
    }

    @Test fun `catalog searches reuse the outline until the tutorial or its questions change`() {
        TutorialMcpFixture("CatalogSearch").use { fixture ->
            fixture.tutorials.store.saveContext(TutorialContext("ctx_search", "搜索", emptyList()))
            val record = fixture.tutorials.create("ctx_search", "教材",
                "开场介绍\n\n<!-- lessplain:step one -->\n\n## 第一步\n\n旧正文", TutorialResourceState())
            var annotations = emptyList<TutorialAnnotation>()
            val search = TutorialCatalogSearch { annotations }

            search.refresh(listOf(record))
            val initial = assertNotNull(search.find(record, "")).first
            assertEquals(emptySet(), assertNotNull(search.find(record, "开场介绍")).second)
            assertEquals(setOf("one"), assertNotNull(search.find(record, "旧正文")).second)

            val renamed = record.copy(title = "新标题")
            search.refresh(listOf(renamed))
            val titleMatch = assertNotNull(search.find(renamed, "新标题"))
            assertSame(initial, titleMatch.first)
            assertNull(titleMatch.second)

            val edited = renamed.copy(markdown = renamed.markdown.replace("旧正文", "新正文"))
            search.refresh(listOf(edited))
            assertNull(search.find(edited, "旧正文"))
            assertEquals(setOf("one"), assertNotNull(search.find(edited, "新正文")).second)

            annotations = listOf(TutorialAnnotation("q_search", record.id, "question", 0, 1, "引文",
                text = "追问", status = "answered", answer = "解答", stepId = "one"))
            search.refresh(listOf(edited))
            assertEquals(setOf("one", "answer:q_search"), assertNotNull(search.find(edited, "解答")).second)

            annotations = emptyList()
            search.refresh(listOf(edited))
            assertNull(search.find(edited, "解答"))
        }
    }
}
