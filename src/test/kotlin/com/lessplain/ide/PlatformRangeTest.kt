package com.lessplain.ide

import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import org.junit.jupiter.api.Test
import org.w3c.dom.Element

/** 检查 Gradle 已处理的插件描述符，防止升级构建工具时自动恢复版本上限。 */
class PlatformRangeTest {
    @Test fun startsAtFirstStable2026_1AndHasNoUpperLimit() {
        val resources = javaClass.classLoader.getResources("META-INF/plugin.xml").asSequence()
        val xml = resources.map { url -> url.openStream().bufferedReader().use { it.readText() } }
            .first { "<id>com.master.lessplain.lessplain</id>" in it }
        val descriptor = DocumentBuilderFactory.newInstance().apply {
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }.newDocumentBuilder().parse(xml.byteInputStream())
        val range = descriptor.getElementsByTagName("idea-version").item(0) as Element
        assertEquals("261.22158.277", range.getAttribute("since-build"))
        assertFalse(range.hasAttribute("until-build"))
    }
}
