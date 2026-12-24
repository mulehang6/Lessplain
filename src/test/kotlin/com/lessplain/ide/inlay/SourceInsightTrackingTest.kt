package com.lessplain.ide.inlay

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.fixtures.IdeaTestFixtureFactory
import com.lessplain.ide.source.EvidenceStatus
import com.lessplain.ide.source.LocatedSource
import com.lessplain.ide.source.LocationStatus
import com.lessplain.ide.source.SourceResolution
import com.lessplain.ide.source.question.SOURCE_NODE_BINDING
import com.lessplain.ide.source.question.SourceNodeBinding
import com.lessplain.ide.uiRead
import com.lessplain.model.SourceAnchor
import com.lessplain.ui.components.UnderstandingUiStyle
import javax.swing.text.StyleConstants
import kotlin.test.*
import org.junit.jupiter.api.Test

/** 原生 Document 与 Editor 的范围跟踪，覆盖没有编辑器和重新打开的窗口。 */
class SourceInsightTrackingTest {
    @Test fun `detail bubble follows last character and asks without any selection`() {
        val fixture = IdeaTestFixtureFactory.getFixtureFactory().createFixtureBuilder("DetailBubble", true).fixture
        fixture.setUp()
        val factory = EditorFactory.getInstance()
        val lifetime = Disposer.newDisposable()
        val document = factory.createDocument("before()\nline1()\nline2()\nafter()")
        lateinit var editor: Editor
        try {
            onEdt { uiRead {
                editor = factory.createEditor(document, fixture.project)
                val marker = SourceInsightMarker(fixture.project, lifetime)
                Disposer.register(lifetime, marker)
                val excerpt = "line1()\nline2()"
                val anchor = SourceAnchor("Example.kt", null, excerpt, "snapshot")
                val detail = com.lessplain.model.NodeDetail(anchor,
                    com.lessplain.model.DetailContext("f", "执行顺序", "first", "两行调用", "先执行第一行\n接着执行第二行"), 0, 2)
                val start = document.text.indexOf(excerpt)
                val resolution = SourceResolution(LocatedSource(LocationStatus.EXACT, EvidenceStatus.UNCHANGED, start),
                    document = document, modificationStamp = document.modificationStamp)
                var asked = 0
                val reading = DetailReading(detail, DetailControls(0, 1, {}, {}, {})) { source, _ ->
                    assertSame(editor, source)
                    asked++
                }
                marker.show(anchor, resolution, "两行调用", navigation(), reading = reading)
                val block = editor.inlayModel.getBlockElementsInRange(0, document.textLength).single()
                assertEquals(start + excerpt.length - 1, block.offset)
                assertFalse(block.renderer is InsightInlayRenderer)
                fun children(c: java.awt.Container): List<java.awt.Component> =
                    c.components.toList() + c.components.filterIsInstance<java.awt.Container>().flatMap(::children)
                val controls = children(editor.contentComponent)
                val text = controls.filterIsInstance<javax.swing.JTextPane>().single()
                assertEquals("两行调用\n${detail.context.body}", text.document.getText(0, text.document.length))
                val titleParagraph = text.styledDocument.getParagraphElement(0).attributes
                val titleStyle = text.styledDocument.getCharacterElement(0).attributes
                val backWidth = controls.single { it.accessibleContext?.accessibleName == "返回节点" }.preferredSize.width
                assertEquals(StyleConstants.ALIGN_CENTER, StyleConstants.getAlignment(titleParagraph))
                assertEquals(backWidth.toFloat(), StyleConstants.getRightIndent(titleParagraph))
                assertTrue(StyleConstants.isBold(titleStyle))
                assertEquals(UnderstandingUiStyle.detailTitleForeground.rgb, StyleConstants.getForeground(titleStyle).rgb)
                val bodyOffset = "两行调用\n".length
                val bodyParagraph = text.styledDocument.getParagraphElement(bodyOffset).attributes
                val bodyStyle = text.styledDocument.getCharacterElement(bodyOffset).attributes
                assertEquals(StyleConstants.ALIGN_LEFT, StyleConstants.getAlignment(bodyParagraph))
                assertFalse(StyleConstants.isBold(bodyStyle))
                assertFalse(bodyStyle.isDefined(StyleConstants.Foreground))
                assertNull(text.selectedText)
                assertFalse(editor.selectionModel.hasSelection())
                val button = controls.filterIsInstance<javax.swing.JButton>().single { it.text == "提问" }
                assertTrue(controls.filterIsInstance<javax.swing.JLabel>().any { it.text == "1 / 2" })
                assertFalse(controls.any { it.accessibleContext?.accessibleName == "下一主题" })
                assertTrue(button.isRolloverEnabled)
                assertEquals(java.awt.Cursor.HAND_CURSOR, button.cursor.type)
                button.size = button.preferredSize
                fun pixels(): IntArray {
                    val image = java.awt.image.BufferedImage(button.width, button.height, java.awt.image.BufferedImage.TYPE_INT_ARGB)
                    val g = image.createGraphics()
                    try { button.paint(g) } finally { g.dispose() }
                    return image.getRGB(0, 0, button.width, button.height, null, 0, button.width)
                }
                val normal = pixels()
                button.model.isRollover = true
                val hover = pixels()
                assertFalse(normal.contentEquals(hover))
                button.model.isArmed = true
                button.model.isPressed = true
                assertFalse(hover.contentEquals(pixels()))
                assertEquals(0, asked)
                button.model.isPressed = false
                button.model.isArmed = false
                assertEquals(1, asked)
                button.model.isRollover = false
                assertContentEquals(normal, pixels())
                marker.show(anchor, resolution, "普通节点", navigation())
                assertFalse(block.isValid)
                assertFalse(text in children(editor.contentComponent))
                button.doClick(0)
                assertEquals(1, asked)
                assertIs<InsightInlayRenderer>(editor.inlayModel.getBlockElementsInRange(0, document.textLength).single().renderer)
                val actions = mutableListOf<String>()
                val topics = DetailControls(0, 2, { actions.add("step:$it") }, { actions.add("topic:$it") }, { actions.add("exit") })
                marker.show(anchor, resolution, "两行调用", navigation(), reading = reading.copy(controls = topics))
                val buttons = children(editor.contentComponent)
                    .filterIsInstance<com.intellij.openapi.actionSystem.impl.ActionButton>()
                    .associateBy { it.accessibleContext.accessibleName }
                val labels = children(editor.contentComponent).filterIsInstance<javax.swing.JLabel>()
                assertTrue(labels.any { it.text == "1 / 2" })
                assertFalse(labels.any { it.text.orEmpty().contains(detail.context.fileTitle) })
                val back = buttons.getValue("返回节点")
                val card = back.parent.parent
                val layout = card.layout as java.awt.BorderLayout
                assertSame(back.parent, layout.getLayoutComponent(java.awt.BorderLayout.WEST))
                assertSame(back, (back.parent.layout as java.awt.BorderLayout).getLayoutComponent(java.awt.BorderLayout.NORTH))
                assertFalse(javax.swing.SwingUtilities.isDescendingFrom(back, layout.getLayoutComponent(java.awt.BorderLayout.SOUTH)))
                assertFalse(buttons.getValue("上一主题").isEnabled)
                assertFalse(buttons.getValue("上一条讲解").isEnabled)
                for (name in listOf("下一条讲解", "下一主题", "返回节点")) {
                    val control = buttons.getValue(name)
                    assertTrue(control.isEnabled)
                    control.actionMap.get("activate").actionPerformed(java.awt.event.ActionEvent(control, 0, "activate"))
                }
                assertEquals(listOf("step:1", "topic:1", "exit"), actions)
                marker.clear()
                val stale = buttons.getValue("下一主题")
                stale.actionMap.get("activate").actionPerformed(java.awt.event.ActionEvent(stale, 0, "activate"))
                assertEquals(3, actions.size)
            } }
        } finally {
            onEdt { uiRead { Disposer.dispose(lifetime); factory.releaseEditor(editor) }; fixture.tearDown() }
        }
    }

    @Test fun `editing before evidence moves hints in existing split and reopened editors`() {
        val fixture = IdeaTestFixtureFactory.getFixtureFactory().createFixtureBuilder("LessplainSourceHintTracking", true).fixture
        fixture.setUp()
        val factory = EditorFactory.getInstance()
        val lifetime = Disposer.newDisposable()
        val editors = mutableListOf<Editor>()
        try {
            lateinit var marker: SourceInsightMarker
            val document = factory.createDocument("// 前面的说明\n    fun example() = 1\n")
            val excerpt = "fun example() = 1"
            val binding = SourceNodeBinding("record", 1, "example", "示例", emptyList())
            onEdt { uiRead {
                marker = SourceInsightMarker(fixture.project, lifetime)
                Disposer.register(lifetime, marker)
                val resolution = SourceResolution(LocatedSource(LocationStatus.EXACT, EvidenceStatus.UNCHANGED, document.text.indexOf(excerpt)),
                    document = document, modificationStamp = document.modificationStamp)
                marker.show(SourceAnchor("Example.kt", null, excerpt, "snapshot"), resolution, "示例函数", navigation(), binding)
                WriteCommandAction.runWriteCommandAction(fixture.project) { document.insertString(0, "// 新增前文\n") }
                editors += factory.createEditor(document, fixture.project)
            } }
            javax.swing.SwingUtilities.invokeAndWait { }
            onEdt { uiRead {
                val first = editors.single()
                assertEquals(binding, first.getUserData(SOURCE_NODE_BINDING), "编辑器创建事件应安装来源；高亮=${first.markupModel.allHighlighters.map { it.customRenderer?.javaClass?.name }}")
                val range = first.markupModel.allHighlighters.single { it.customRenderer is SourceSweepRenderer }
                assertEquals(document.text.indexOf(excerpt), range.startOffset)
                assertEquals(binding, first.getUserData(SOURCE_NODE_BINDING))
                WriteCommandAction.runWriteCommandAction(fixture.project) { document.insertString(range.startOffset, "    ") }
                val inlay = first.inlayModel.getBlockElementsInRange(0, document.textLength).single()
                val renderer = inlay.renderer as InsightInlayRenderer
                assertEquals(sourceBlockBounds(first, range.startOffset, range.endOffset)!!.x, renderer.hintBounds(inlay).x)
                editors += factory.createEditor(document, fixture.project)
            } }
            javax.swing.SwingUtilities.invokeAndWait { }
            onEdt { uiRead {
                editors.forEach { editor ->
                    val range = editor.markupModel.allHighlighters.single { it.customRenderer is SourceSweepRenderer }
                    assertEquals(document.text.indexOf(excerpt), range.startOffset)
                    assertEquals(excerpt, document.charsSequence.subSequence(range.startOffset, range.endOffset).toString())
                }
                editors.forEach(factory::releaseEditor); editors.clear()
                WriteCommandAction.runWriteCommandAction(fixture.project) { document.deleteString(0, document.text.indexOf(excerpt)) }
                editors += factory.createEditor(document, fixture.project)
            } }
            javax.swing.SwingUtilities.invokeAndWait { }
            onEdt { uiRead {
                assertEquals(0, editors.single().markupModel.allHighlighters.single { it.customRenderer is SourceSweepRenderer }.startOffset)
                assertEquals(binding, editors.single().getUserData(SOURCE_NODE_BINDING))
            } }
        } finally { onEdt { uiRead { Disposer.dispose(lifetime); editors.forEach(factory::releaseEditor) }; fixture.tearDown() } }
    }

    @Test fun `changed excerpt without an editor never installs a stale hint or binding`() {
        val fixture = IdeaTestFixtureFactory.getFixtureFactory().createFixtureBuilder("LessplainStaleSourceHint", true).fixture
        fixture.setUp()
        val factory = EditorFactory.getInstance()
        val lifetime = Disposer.newDisposable()
        var editor: Editor? = null
        var invalidations = 0
        try {
            val document = factory.createDocument("val original = 1")
            onEdt { uiRead {
                val marker = SourceInsightMarker(fixture.project, lifetime)
                Disposer.register(lifetime, marker)
                marker.show(SourceAnchor("Example.kt", null, document.text, "snapshot"),
                    SourceResolution(LocatedSource(LocationStatus.EXACT, EvidenceStatus.UNCHANGED, 0), document = document, modificationStamp = document.modificationStamp),
                    "旧说明", navigation { invalidations++ }, SourceNodeBinding("record", 1, "node", "旧来源", emptyList()))
                WriteCommandAction.runWriteCommandAction(fixture.project) { document.setText("val replacement = 2") }
                editor = factory.createEditor(document, fixture.project)
            } }
            javax.swing.SwingUtilities.invokeAndWait { }
            onEdt { uiRead {
                assertEquals(1, invalidations)
                val current = assertNotNull(editor)
                assertNull(current.getUserData(SOURCE_NODE_BINDING))
                assertTrue(current.markupModel.allHighlighters.none { it.customRenderer is SourceSweepRenderer })
                assertTrue(current.inlayModel.getBlockElementsInRange(0, document.textLength).isEmpty())
            } }
        } finally { onEdt { uiRead { Disposer.dispose(lifetime); editor?.let(factory::releaseEditor) }; fixture.tearDown() } }
    }

    private fun navigation(invalidated: () -> Unit = {}) = SourceInlayNavigation(false, false, {}, {}, evidenceChanged = invalidated)
    private fun onEdt(action: () -> Unit) = ApplicationManager.getApplication().invokeAndWait(action)
}
