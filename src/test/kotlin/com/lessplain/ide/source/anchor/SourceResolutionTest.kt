package com.lessplain.ide.source.anchor

import com.intellij.openapi.editor.Document
import com.lessplain.ide.source.EvidenceStatus
import com.lessplain.ide.source.LocatedSource
import com.lessplain.ide.source.LocationStatus
import com.lessplain.ide.source.SourceResolution
import java.lang.reflect.Proxy
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class SourceResolutionTest {
    @Test fun `editing after background resolution invalidates the offset snapshot before UI application`() {
        var stamp = 12L
        val document = Proxy.newProxyInstance(Document::class.java.classLoader, arrayOf(Document::class.java)) { _, method, _ ->
            when (method.name) {
                "getModificationStamp" -> stamp
                else -> error("Unexpected document access: ${method.name}")
            }
        } as Document
        val resolved = SourceResolution(LocatedSource(LocationStatus.EXACT, EvidenceStatus.UNCHANGED, 3),
            document = document, modificationStamp = stamp)
        assertTrue(resolved.isCurrent())
        stamp++
        assertFalse(resolved.isCurrent())
    }
}
