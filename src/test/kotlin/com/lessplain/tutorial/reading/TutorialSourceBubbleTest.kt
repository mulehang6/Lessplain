package com.lessplain.tutorial.reading

import com.intellij.openapi.editor.ex.EditorEx
import com.intellij.openapi.fileEditor.FileEditorManager
import com.lessplain.ide.uiRead
import com.lessplain.tutorial.TutorialContext
import com.lessplain.tutorial.TutorialMcpFixture
import com.lessplain.tutorial.TutorialResourceState
import com.lessplain.tutorial.annotation.tutorialSelectionAnchor
import com.lessplain.tutorial.catalog.tutorialOutline
import com.lessplain.tutorial.editor.TutorialEditorView
import java.awt.Component
import java.awt.Container
import kotlin.test.*
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Test

class TutorialSourceBubbleTest {
    @Test fun `editing and a single question stay inside the reserved bubble`() {
        TutorialMcpFixture("InlineBubbleForm").use { fixture ->
            val source = fixture.source()["sourceId"]!!.jsonPrimitive.content
            fixture.tutorials.store.saveContext(TutorialContext("ctx_form", "原位输入", listOf(source)))
            val markdown = "<!-- lessplain:step first source=$source -->\n\n原解释。"
            val record = fixture.tutorials.create("ctx_form", "教材", markdown, TutorialResourceState())
            fixture.onEdt { uiRead {
                val target = FileEditorManager.getInstance(fixture.project).selectedTextEditor as EditorEx
                target.component.setSize(450, 400); repeat(3) { layout(target.component) }
                val view = TutorialEditorView(fixture.project, record.id, panel = true, guided = true)
                try {
                    view.active(true); view.enterStep()
                    val bubble = assertNotNull(fixture.tutorials.sourceBubble)
                    bubble.hover.handle(java.awt.event.MouseEvent(target.contentComponent, java.awt.event.MouseEvent.MOUSE_MOVED, 0, 0,
                        bubble.card.x + 20, bubble.card.y + 20, 0, false))
                    assertTrue(com.intellij.openapi.editor.impl.EditorMouseHoverPopupControl.arePopupsDisabled(target))
                    bubble.hover.handle(java.awt.event.MouseEvent(target.contentComponent, java.awt.event.MouseEvent.MOUSE_MOVED, 0, 0, -1, -1, 0, false))
                    assertFalse(com.intellij.openapi.editor.impl.EditorMouseHoverPopupControl.arePopupsDisabled(target))
                    val originalBounds = java.awt.Rectangle(bubble.card.bounds)
                    val snapshot = java.awt.image.BufferedImage(bubble.card.width, bubble.card.height, java.awt.image.BufferedImage.TYPE_INT_ARGB)
                    target.setPurePaintingMode(true)
                    try {
                        bubble.refresh()
                        snapshot.createGraphics().let { g -> try { bubble.card.paint(g) } finally { g.dispose() } }
                    } finally { target.setPurePaintingMode(false) }
                    assertEquals(originalBounds, bubble.card.bounds, "源码预览绘制不能改变真实气泡的位置")
                    assertTrue((0 until snapshot.height).all { y -> (0 until snapshot.width).all { x -> snapshot.getRGB(x, y) == 0 } }, "源码缩略预览不能复制讲解气泡")
                    bubble.preview.select(0, 3)
                    val forward = assertNotNull(tutorialSelectionAnchor(bubble.preview))
                    val lastChar = assertNotNull(bubble.preview.modelToView2D(2)).bounds
                    assertTrue(forward.y <= lastChar.y + lastChar.height + com.intellij.util.ui.JBUI.scale(1), "按钮紧贴字形，不额外叠加行距")
                    bubble.preview.caretPosition = 3; bubble.preview.moveCaretPosition(0)
                    val reverse = assertNotNull(tutorialSelectionAnchor(bubble.preview))
                    assertEquals(forward.y, reverse.y, "同一行反向选择仍贴近实际文字")
                    bubble.preview.select(0, 0)
                    val form = bubble.form
                    form.edit(assertNotNull(view.steps.current))
                    assertSame(bubble.card, form.panel.parent)
                    assertNull(bubble.preview.parent)
                    form.input.text = "改好的 **解释**。"
                    form.commit()
                    assertContains(view.editor.document.text, "改好的 **解释**")
                    assertContains(bubble.preview.text, "改好的 解释")
                    assertFalse(form.panel.isVisible)
                    val draft = view.steps.question("改好的", null)
                    form.ask(draft)
                    assertTrue(form.cancel.isEnabled)
                    form.input.text = "为什么这样处理？"
                    form.ask(view.steps.question("另一处", null))
                    assertEquals("为什么这样处理？", form.input.text, "重复入口只聚焦已有问题框")
                    assertEquals(1, fixture.tutorials.store.annotations(record.id).size)
                    assertTrue(form.panel.parent is Container)
                    assertEquals(bubble.card.height, bubble.inlay!!.heightInPixels)
                    form.commit()
                    val submitted = fixture.tutorials.store.annotations(record.id).single()
                    assertEquals("pending", submitted.status)
                    assertEquals("改好的", submitted.quote)
                    assertEquals("first", submitted.stepId)
                    assertFalse(form.input.isEditable)
                    form.commit()
                    assertEquals(1, fixture.tutorials.store.annotations(record.id).size)
                } finally { view.close() }
            } }
        }
    }

    @Test fun `horizontal scrolling keeps the entire bubble visible and structure replaces presentation mode`() {
        TutorialMcpFixture("HorizontalBubble").use { fixture ->
            val code = "prefix ".repeat(50) + "factoryClass"
            val source = fixture.source(code, "factoryClass")["sourceId"]!!.jsonPrimitive.content
            fixture.tutorials.store.saveContext(TutorialContext("ctx_horizontal", "横向滚动", listOf(source)))
            val record = fixture.tutorials.create("ctx_horizontal", "教材", "<!-- lessplain:step intro -->\n\n先了解平台回调。\n\n<!-- lessplain:step one source=$source -->\n\n## 工厂\n\n指定负责创建内容的类。", TutorialResourceState())
            fixture.onEdt { uiRead {
                val target = FileEditorManager.getInstance(fixture.project).selectedTextEditor as EditorEx
                target.settings.isUseSoftWraps = false
                target.component.setSize(450, 300)
                repeat(3) { layout(target.component) }
                val view = TutorialEditorView(fixture.project, record.id, panel = true, guided = true)
                try {
                    assertEquals(listOf("编辑", "编辑和预览", "预览"), view.tabActions.getChildren(null).map { it.templatePresentation.text })
                    view.active(true); view.enterStep()
                    val introduction = assertNotNull(fixture.tutorials.sourceBubble)
                    assertContains(introduction.preview.text, "先了解平台回调")
                    assertTrue(introduction.card.y + introduction.card.height <= target.offsetToXY(code.indexOf("factoryClass")).y)
                    view.steps.move(1)
                    val bubble = assertNotNull(fixture.tutorials.sourceBubble)
                    target.scrollingModel.disableAnimation()
                    target.scrollingModel.scrollHorizontally(150)
                    val area = target.scrollingModel.visibleArea
                    assertTrue(area.x > 0)
                    assertTrue(bubble.card.x >= area.x)
                    assertTrue(bubble.card.x + bubble.card.width <= area.x + area.width)
                    assertTrue(bubble.card.height < 180, "短文高度随内容计算，不保留大片空白")
                    target.scrollingModel.enableAnimation()
                } finally { view.close() }
            } }
        }
    }

    @Test fun `block bubble follows the exact range without creating source lines and keeps links independent`() {
        TutorialMcpFixture("TutorialSourceBubble").use { fixture ->
            val code = (1..90).joinToString("\n") { if (it == 45) "register(id = \"Understanding\", factory = \"MyFactory\")" else "line_$it" }
            val source = fixture.source(code, "id = \"Understanding\", factory = \"MyFactory\"")["sourceId"]!!.jsonPrimitive.content
            var reference = ""
            fixture.onEdt { reference = fixture.tutorials.sources.resolve("Flow.txt", code, "line_80").id }
            fixture.tutorials.store.saveContext(TutorialContext("ctx_bubble", "气泡", listOf(source)))
            val record = fixture.tutorials.create("ctx_bubble", "教材", "<!-- lessplain:step id source=$source -->\n\n## 不在气泡重复的标题\n\nid 指定窗口身份。\n\n```kotlin source=$reference\nline_80\n```\n\n<!-- lessplain:step background -->\n\n背景解释。", TutorialResourceState())
            fixture.onEdt { uiRead {
                val target = FileEditorManager.getInstance(fixture.project).selectedTextEditor as EditorEx
                target.settings.isUseSoftWraps = true
                target.component.setSize(340, 400)
                repeat(3) { layout(target.component) }
                target.foldingModel.runBatchFoldingOperation {
                    target.foldingModel.addFoldRegion(code.indexOf("register("), code.indexOf("register(") + "register(id = \"Understanding\", factory = \"MyFactory\")".length, "…")?.isExpanded = false
                }
                val text = target.document.text
                val lines = target.document.lineCount
                val selection = target.selectionModel.selectedText
                val view = TutorialEditorView(fixture.project, record.id, panel = true, guided = true)
                try {
                    view.active(true); view.enterStep()
                    val bubble = assertNotNull(fixture.tutorials.sourceBubble)
                    val inlay = assertNotNull(bubble.inlay)
                    assertTrue(target.foldingModel.allFoldRegions.all { it.isExpanded }, "显式定位展开遮住目标代码的折叠")
                    assertEquals(code.indexOf("MyFactory\"") + "MyFactory\"".length - 1, inlay.offset)
                    assertContains(bubble.preview.text, "id 指定窗口身份")
                    assertFalse(bubble.preview.text.contains("不在气泡重复的标题"))
                    assertFalse(bubble.preview.text.contains("背景解释"))
                    assertEquals(text, target.document.text)
                    assertEquals(lines, target.document.lineCount)
                    assertEquals(selection, target.selectionModel.selectedText)
                    bubble.card.doLayout()
                    val textBounds = java.awt.Rectangle(bubble.preview.bounds)
                    repeat(3) { bubble.card.preferredSize }
                    assertEquals(textBounds, bubble.preview.bounds, "测量尺寸不能把正文压成 1 像素")
                    assertTrue(bubble.preview.height > 1)
                    for (width in listOf(500, 240, 340)) {
                        target.component.setSize(width, 400)
                        repeat(3) { layout(target.component) }
                        bubble.refresh()
                        assertEquals(inlay.heightInPixels, bubble.card.height, "气泡高度必须与编辑器预留空间一致")
                        val nextLine = target.offsetToXY(target.document.getLineStartOffset(45)).y
                        assertTrue(bubble.card.y + bubble.card.height <= nextLine, "气泡不能覆盖后面的源码行")
                        val size = bubble.card.size
                        val image = java.awt.image.BufferedImage(size.width, size.height, java.awt.image.BufferedImage.TYPE_INT_ARGB)
                        image.createGraphics().let { g -> try { bubble.card.paint(g) } finally { g.dispose() } }
                        val area = bubble.preview.bounds
                        assertTrue((area.y until area.y + area.height).any { y ->
                            (area.x + 10 until area.x + area.width - 10).any { x -> image.getRGB(x, y) != bubble.card.background.rgb }
                        }, "实际离屏绘制必须包含正文像素")
                    }
                    bubble.preview.caret.isVisible = true
                    bubble.preview.select(0, 2)
                    assertFalse(bubble.preview.selectedText.isNullOrEmpty(), "隐藏插入光标仍允许选择文字")
                    bubble.preview.select(0, 0)
                    assertFalse(bubble.previous.isEnabled)
                    assertTrue(bubble.next.isEnabled)
                    val oldSize = bubble.preview.font.size2D
                    target.setFontSize(target.colorsScheme.editorFontSize + 2)
                    assertTrue(bubble.preview.font.size2D > oldSize, "气泡跟随所属源码编辑器的字体缩放")
                    inlay.bounds?.let { bounds -> assertTrue(bounds.y >= target.offsetToXY(inlay.offset).y + target.lineHeight) }
                    val location = inlay.bounds
                    target.scrollingModel.disableAnimation()
                    target.scrollingModel.scrollVertically(0)
                    assertEquals(location, inlay.bounds, "气泡使用文档坐标，不吸附视口边缘")
                    target.scrollingModel.enableAnimation()
                    view.active(false)
                    val part = bubble.preview.model.parts.single { it.block.sourceId == reference }
                    bubble.preview.setSize(300, 300)
                    val bounds = assertNotNull(bubble.preview.modelToView2D(part.from)).bounds
                    bubble.preview.openLink(java.awt.Point(bounds.x + 1, bounds.y + bounds.height / 2))
                    assertSame(bubble, fixture.tutorials.sourceBubble)
                    assertEquals("id", view.steps.stepId)
                    assertEquals("line_80", target.selectionModel.selectedText)
                    view.steps.locate()
                    assertEquals("id", view.steps.stepId)
                    view.active(true); view.steps.move(1)
                    val background = assertNotNull(fixture.tutorials.sourceBubble, "背景步骤继续在相关代码旁阅读")
                    assertContains(background.preview.text, "背景解释")
                    repeat(12) {
                        view.steps.move(-1)
                        val current = assertNotNull(fixture.tutorials.sourceBubble)
                        val pane = current.preview
                        val end = assertNotNull(pane.modelToView2D(pane.document.length)).bounds
                        assertTrue(end.y + end.height <= pane.height, "反复切步后末行仍完整显示")
                        val before = java.awt.Rectangle(current.card.bounds)
                        pane.select(0, pane.document.length)
                        assertEquals(before, current.card.bounds, "选字不能移动气泡")
                        var spacerHeight = 10
                        val spacer = target.inlayModel.addBlockElement(0, true, true, 0, object : com.intellij.openapi.editor.EditorCustomElementRenderer {
                            override fun calcWidthInPixels(inlay: com.intellij.openapi.editor.Inlay<*>) = 1
                            override fun calcHeightInPixels(inlay: com.intellij.openapi.editor.Inlay<*>) = spacerHeight
                        })!!
                        try {
                            target.inlayModel.execute(true) { spacerHeight += 10; spacer.update() }
                            val reserved = assertNotNull(current.inlay!!.bounds)
                            assertEquals(reserved.y, current.card.y, "AIR 等组件批量更新后重新定位，不在批处理内查询坐标")
                        } finally { com.intellij.openapi.util.Disposer.dispose(spacer) }
                        view.steps.move(1)
                    }
                } finally { view.close() }
                assertNull(fixture.tutorials.sourceBubble)
            } }
        }
    }

    @Test fun `answers append to the sequence without switching current point and can be questioned again`() {
        TutorialMcpFixture("TutorialBubbleAnswers").use { fixture ->
            val source = fixture.source()["sourceId"]!!.jsonPrimitive.content
            fixture.tutorials.store.saveContext(TutorialContext("ctx_answers", "后续步骤", listOf(source)))
            val markdown = "<!-- lessplain:step first source=$source -->\n\n原解释。\n\n<!-- lessplain:step second -->\n\n下一主题。"
            val record = fixture.tutorials.create("ctx_answers", "教材", markdown, TutorialResourceState())
            fixture.onEdt { uiRead {
                val view = TutorialEditorView(fixture.project, record.id, panel = true, guided = true)
                try {
                    val draft = view.steps.question(null, null).copy(text = "为什么？", status = "pending")
                    fixture.tutorials.store.createAnnotation(draft)
                    fixture.tutorials.answer(draft.id, "第一份回答。", null)
                    view.refresh()
                    assertEquals("first", view.steps.stepId)
                    assertContains(view.preview.text, "原解释")
                    view.steps.move(1)
                    assertEquals("answer:${draft.id}", view.steps.stepId)
                    assertContains(view.preview.text, "第一份回答")
                    assertFalse(view.preview.text.contains("下一主题"))
                    val followUp = view.steps.question("第一份回答", null).copy(text = "再问一次", status = "pending")
                    assertEquals(draft.id, followUp.parentId)
                    assertEquals("first", followUp.stepId)
                    assertEquals(source, followUp.stepSourceId)
                    fixture.tutorials.store.createAnnotation(followUp)
                    fixture.tutorials.answer(followUp.id, "第二份回答。", null)
                    view.refresh()
                    val outline = tutorialOutline(markdown, fixture.tutorials.store.annotations(record.id))
                    assertEquals("answer:${draft.id}", outline.single { it.id == "answer:${followUp.id}" }.parent)
                    assertEquals("answer:${draft.id}", view.steps.stepId)
                    view.steps.move(1)
                    assertContains(view.preview.text, "第二份回答")
                    view.steps.move(1)
                    assertEquals("second", view.steps.stepId)
                    assertEquals(markdown, fixture.tutorials.document(record.id).text)
                } finally { view.close() }
            } }
        }
    }

    private fun layout(component: Component) {
        if (component is Container) { component.doLayout(); component.components.forEach(::layout) }
    }
}
