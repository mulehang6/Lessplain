package com.lessplain.ide.source

import com.lessplain.model.SourceAnchor
import kotlin.test.assertContains
import org.junit.jupiter.api.Test

class StaleSourceContextCopyTest {
    @Test fun `graph repair text retain frozen anchors and new source`() {
        val anchor = SourceAnchor("Shared.kt", "refresh", "old()", "rev-old", lineHint = 2)
        val current = currentSourceExcerpt("fun refresh() {\n    newCall()\n}", anchor)
        listOf(
            StaleSourceContext("graph", 2, "节点 ID：node", anchor, "lessplain_graph_update"),
        ).forEach { context ->
            val text = formatStaleSourceContext(context, current)
            listOf(context.materialId, context.revision.toString(), context.location, context.updateTool,
                "lessplain_source_resolve", "Shared.kt", "old()", "rev-old", "newCall()").forEach { assertContains(text, it) }
        }
    }
}
