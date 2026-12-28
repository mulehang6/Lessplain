package com.lessplain.ide.source

import com.intellij.diff.DiffContext
import com.intellij.diff.DiffExtension
import com.intellij.diff.tools.fragmented.UnifiedDiffViewer
import com.intellij.diff.tools.simple.SimpleDiffViewer
import com.intellij.diff.tools.util.base.DiffViewerBase
import com.intellij.diff.util.DiffUserDataKeys
import com.intellij.diff.util.Side
import com.intellij.openapi.editor.ex.EditorEx
import com.intellij.openapi.util.Disposer
import com.lessplain.explore.changes.DiffLocation
import com.lessplain.explore.changes.Snapshot
import com.lessplain.explore.changes.Versions
import com.lessplain.ide.inlay.DetailReading
import com.lessplain.ide.inlay.SourceInlayNavigation
import com.lessplain.ide.source.anchor.captureEditorAnchor
import com.lessplain.ide.source.question.SOURCE_NODE_BINDING
import com.lessplain.ide.source.question.SourceNodeBinding
import com.lessplain.mcp.GraphMcpFixture
import com.lessplain.model.DetailContext
import com.lessplain.model.NodeDetail
import com.lessplain.model.SourceAnchor
import com.lessplain.storage.sha256
import java.awt.Dimension
import kotlin.test.*
import org.junit.jupiter.api.Test

/** 用平台原生 viewer 在离屏测试项目内重算差异，覆盖模式切换、左右侧与旧选择清理。 */
class SemanticDiffTest {
    @Test fun remapAfterSwitchingViewersAndSteppingAcrossSides() {
        GraphMcpFixture("SemanticDiff").use { f ->
            val file = Snapshot("price.txt", "start\nold rate=20\nend\n", "start\nnew rate=30\nend\n", Versions("a", "b"))
            val context = context(f)
            val session = DiffSession(file)
            fun step(old: Boolean) {
                val line = if (old) "old rate=20" else "new rate=30"
                val anchor = SourceAnchor(file.path, null, line, if (old) file.oldVersion else file.newVersion,
                    focusStart = 9, focusEnd = 11)
                val detail = NodeDetail(anchor, DetailContext("rates", "费率", "new", "新值", "费率上调"), 0, 1)
                val hint = SourceHint(anchor, "费率", SourceInlayNavigation(false, false, {}, {}),
                    SourceNodeBinding("r", 1, "n", "费率", listOf("n")),
                    if (old) null else DetailReading(detail, null, null))
                session.update(requireNotNull(file.locate(anchor)), hint, true)
            }
            f.onEdt {
                step(true)
                val request = session.request(f.project)
                assertEquals(true, request.getUserData(DiffUserDataKeys.FORCE_READ_ONLY))
                assertEquals(listOf("a", "b"), request.contentTitles)
                assertEquals(Side.LEFT, request.getUserData(DiffUserDataKeys.SCROLL_TO_LINE)?.first)
                val extension = DiffExtension.EP_NAME.extensionList.filterIsInstance<SemanticDiffExtension>().single()
                for (unified in listOf(false, true)) {
                    val viewer = if (unified) UnifiedDiffViewer(context, request) else SimpleDiffViewer(context, request)
                    try {
                        extension.onViewerCreated(viewer, context, request)
                        viewer.init()
                        viewer.rediff(true)
                        for (old in listOf(true, false, true)) {
                            step(old)
                            val editor = if (viewer is UnifiedDiffViewer) viewer.editor
                                else (viewer as SimpleDiffViewer).getEditor(if (old) Side.LEFT else Side.RIGHT)
                            assertEquals("n", editor.getUserData(SOURCE_NODE_BINDING)?.nodeId)
                            if (viewer is SimpleDiffViewer) {
                                assertNull(viewer.getEditor(if (old) Side.RIGHT else Side.LEFT).getUserData(SOURCE_NODE_BINDING))
                            }
                            val offset = editor.caretModel.offset
                            editor.selectionModel.setSelection(offset, offset + 2)
                            val anchor = assertNotNull(captureEditorAnchor(f.project, editor))
                            assertEquals(if (old) "20" else "30", anchor.focusedText)
                            assertEquals(sha256(if (old) file.before else file.after), anchor.version)
                        }
                    } finally {
                        Disposer.dispose(viewer)
                    }
                }
                session.clear()
            }
        }
    }

    private fun context(f: GraphMcpFixture) = object : DiffContext() {
        override fun getProject() = f.project
        override fun isWindowFocused() = false
        override fun isFocusedInWindow() = false
        override fun requestFocusInWindow() {}
    }

    @Test fun firstClickSurvivesLateViewportLayoutAndInitialScroll() {
        GraphMcpFixture("FirstDiffFocus").use { f ->
            val context = context(f)
            fun lines(side: String) = (1..120).joinToString("\n") { "$side value $it." }
            val file = Snapshot("long.txt", lines("old"), lines("new"), Versions("a", "b"))
            for (unified in listOf(false, true)) for (detail in listOf(false, true)) {
                val session = DiffSession(file)
                val text = if (detail) "new value 88." else "old value 88."
                val anchor = SourceAnchor(file.path, null, text, if (detail) file.newVersion else file.oldVersion,
                    focusStart = 10, focusEnd = 12)
                val reading = if (detail) DetailReading(NodeDetail(anchor,
                    DetailContext("f", "标题", "s", "新值", "第一行\n第二行\n第三行"), 0, 1), null, null) else null
                val hint = SourceHint(anchor, "值", SourceInlayNavigation(false, false, {}, {}),
                    SourceNodeBinding("r", 1, "n", "值", listOf("n")), reading)
                lateinit var viewer: DiffViewerBase
                lateinit var editor: EditorEx
                try {
                    f.onEdt {
                        session.update(requireNotNull(file.locate(anchor)), hint, true)
                        val request = session.request(f.project)
                        val active = if (unified) UnifiedDiffViewer(context, request) else SimpleDiffViewer(context, request)
                        viewer = active
                        session.bind(active)
                        active.init()
                        active.rediff(true)
                        editor = if (active is UnifiedDiffViewer) active.editor
                            else (active as SimpleDiffViewer).getEditor(if (detail) Side.RIGHT else Side.LEFT)
                        // 模拟 IDE 在首次重算后恢复默认位置，此时不能再次调用 session.update。
                        editor.caretModel.moveToOffset(0)
                        val viewport = editor.scrollPane.viewport
                        viewport.viewSize = Dimension(540, editor.contentComponent.preferredSize.height)
                        viewport.extentSize = Dimension(500, 220)
                        editor.scrollingModel.scrollVertically(0)
                    }
                    f.onEdt {
                        val expected = editor.document.text.indexOf(text) + 10
                        val mode = "unified=$unified, detail=$detail"
                        assertEquals(expected, editor.caretModel.offset, mode)
                        val area = editor.scrollingModel.visibleArea
                        val y = editor.offsetToXY(expected).y
                        assertTrue(y >= area.y && y + editor.lineHeight <= area.maxY, "$mode line=$y area=$area")
                        val block = editor.inlayModel.getBlockElementsInRange(expected - 10, expected + 2).single()
                        val bounds = assertNotNull(block.bounds)
                        assertTrue(bounds.y >= area.y && bounds.maxY <= area.maxY, "$mode block=$bounds area=$area")
                    }
                    // 离开讲解后，排队中的定位不能再覆盖用户移动后的光标。
                    f.onEdt {
                        session.update(requireNotNull(file.locate(anchor)), hint, true)
                        session.clear()
                        editor.caretModel.moveToOffset(0)
                    }
                    f.onEdt { assertEquals(0, editor.caretModel.offset) }
                } finally {
                    f.onEdt {
                        session.clear()
                        Disposer.dispose(viewer)
                    }
                }
            }
        }
    }

    @Test fun mixedUnifiedLinesNeverIncludeTheOppositeChange() {
        val location = DiffLocation(6..7, oldSide = true, column = 1)
        fun ranges(mapped: (Int) -> Int) = diffFocusRanges("old\nend", location, mapped) {
            if (it < 0) null else it * 5
        }
        assertEquals(listOf(26..29, 40..42), ranges { if (it == 5) 5 else 8 })
        assertEquals(listOf(41..47), ranges { it + 3 })
        assertTrue(ranges { -1 }.isEmpty())
    }
}
