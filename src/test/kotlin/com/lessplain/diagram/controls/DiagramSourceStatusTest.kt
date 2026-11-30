package com.lessplain.diagram.controls

import com.lessplain.diagram.createUnderstandingDiagram
import com.lessplain.model.GraphNode
import com.lessplain.model.UnderstandingGraph
import com.lessplain.model.UnderstandingRecord
import javax.swing.SwingUtilities
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class DiagramSourceStatusTest {
    @Test
    fun `failed source navigation exposes its reason and clearing selection removes it`() {
        SwingUtilities.invokeAndWait {
            val record = UnderstandingRecord("root", 1, null, null, "测试", "", null,
                UnderstandingGraph(listOf(GraphNode("a", "A")), emptyList()), 0)
            val diagram = createUnderstandingDiagram(record)
            try {
                diagram.setSize(600, 400)
                val status = diagram.sourceStatus
                val controls = diagram.controls
                controls.updateSteps(hasPrevious = true, hasNext = true)
                controls.updateRoute(visible = true, choosing = false, notice = null, action = {})
                diagram.doLayout()
                val stepBounds = controls.previousButton.bounds
                val selection = "root" to "a"
                assertFalse(status.isVisible)
                for (message in listOf("原片段已变化", "源码定位失败：当前文件中找不到对应证据",
                    "仅定位到所属函数，原片段已变化", "源码定位失败：" + "较长的诊断信息".repeat(30))) {
                    status.showForSelection(message, selection, selection)
                    diagram.doLayout()
                    assertTrue(status.isVisible)
                    assertFalse(status.isOpaque)
                    assertNotNull(status.icon)
                    assertEquals(message, status.accessibleContext.accessibleName)
                    assertTrue(status.toolTipText.contains(message))
                    assertEquals(stepBounds, controls.previousButton.bounds)
                    assertEquals(stepBounds.y, status.y)
                    assertEquals(stepBounds.width, status.width)
                    assertTrue(status.x >= controls.routeButton.x + controls.routeButton.width)
                }
                diagram.setSize(136, 200)
                diagram.doLayout()
                assertTrue(status.x + status.width <= diagram.width)
                assertTrue(status.y + status.height <= diagram.height)
                for (button in listOf(controls.previousButton, controls.nextButton, controls.routeButton)) {
                    assertFalse(status.bounds.intersects(button.bounds))
                }
                controls.updateSteps(hasPrevious = false, hasNext = false)
                controls.updateRoute(visible = false, choosing = false, notice = null, action = null)
                assertEquals(stepBounds.x, status.x)
                assertTrue(status.y >= diagram.height - status.height - 12)

                status.showForSelection(null, selection, selection)
                assertFalse(status.isVisible)
                assertEquals("", status.accessibleContext.accessibleName)
                status.showForSelection("旧节点失败", selection, "root" to "b")
                assertFalse(status.isVisible)
                status.showForSelection("其他记录失败", selection, "other" to "a")
                assertFalse(status.isVisible)
                status.showForSelection("无节点失败", null, null to null)
                assertFalse(status.isVisible)
            } finally { diagram.dispose() }
        }
    }
}
