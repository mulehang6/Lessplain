package com.lessplain.ide.canvas

import com.intellij.ide.util.PropertiesComponent
import com.lessplain.tutorial.TutorialMcpFixture
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class PanelDisplayStateStoreTest {
    @Test fun `split settings restore and clamp invalid proportions`() {
        TutorialMcpFixture("PanelDisplaySettings").use { fixture ->
            fixture.onEdt {
                val store = PanelDisplayStateStore(PropertiesComponent.getInstance(fixture.project))
                val display = PanelDisplay(store)
                assertFalse(display.split)
                display.splitProportion = .73f
                display.ensureSplit()
                display.ensureSplit()
                val restored = PanelDisplay(store)
                assertTrue(restored.split)
                assertEquals(.73f, restored.splitProportion)
                restored.toggleSplit()
                assertFalse(PanelDisplay(store).split)
                store.save(PanelSplitState(true, 2f))
                assertEquals(.85f, PanelDisplay(store).splitProportion)
                store.save(PanelSplitState(true, Float.NaN))
                assertEquals(.5f, PanelDisplay(store).splitProportion)
            }
        }
    }
}
