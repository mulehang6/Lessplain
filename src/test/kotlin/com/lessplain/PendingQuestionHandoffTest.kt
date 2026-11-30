package com.lessplain

import com.lessplain.core.UnderstandingCore
import com.lessplain.core.replaceQuestionClipboard
import com.lessplain.ide.results.formatUnifiedPending
import com.lessplain.model.GraphNode
import com.lessplain.model.SourceAnchor
import com.lessplain.model.UnderstandingGraph
import com.lessplain.storage.UnderstandingRepository
import com.lessplain.storage.projectPendingQuestions
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class PendingQuestionHandoffTest {
    @TempDir lateinit var directory: Path

    @Test fun `unified copy keeps original question order without copying source bodies`() {
        UnderstandingRepository(directory).use { repository ->
            val core = UnderstandingCore(repository)
            val graph = UnderstandingGraph(listOf(GraphNode("n", "节点")), emptyList())
            val root = core.present(4, "root", "根标题", graph, "root")
            val captured = core.captureContext(root.id, "n")
            val source = SourceAnchor("src/Source.kt", "run", "private source body", "version")
            val context = captured.copy(token = "frozen-selection", anchor = source)
            repository.putContext(context)
            val raw = "保留中文 & <特殊字符>\n  第二行的缩进"
            val first = core.prepareQuestion(raw, context.token).question
            val second = core.prepareQuestion("第二个问题", captured.token).question

            val before = repository.projectPendingQuestions()
            val text = formatUnifiedPending(before)
            assertEquals(listOf(first.id, second.id), before.map { it.id })
            assertTrue(text.indexOf(first.id) in 0 until text.indexOf(second.id))
            assertTrue(raw in text)
            assertTrue(context.token in text)
            assertTrue(source.text !in text)
            assertEquals(before, repository.projectPendingQuestions())
        }
    }

    @Test fun `clipboard preserves non text contents and does not write when original cannot be read`() {
        val original = object : Transferable {
            override fun getTransferDataFlavors(): Array<DataFlavor> = arrayOf(DataFlavor.javaFileListFlavor)
            override fun isDataFlavorSupported(flavor: DataFlavor): Boolean = flavor == DataFlavor.javaFileListFlavor
            override fun getTransferData(flavor: DataFlavor): Any = listOf(java.io.File("sample.kt"))
        }
        var clipboard: Transferable = original
        var writes = 0
        val copy = "提问文本"
        assertFailsWith<IllegalStateException> {
            replaceQuestionClipboard(copy, { clipboard }) {
                clipboard = it
                if (++writes == 1) error("写入失败")
            }
        }
        assertSame(original, clipboard)
        assertTrue(clipboard.isDataFlavorSupported(DataFlavor.javaFileListFlavor))
        writes = 0
        assertFailsWith<IllegalStateException> {
            replaceQuestionClipboard(copy, { error("无法读取原剪贴板") }) { writes++ }
        }
        assertEquals(0, writes)
        assertSame(original, clipboard)
    }
}
