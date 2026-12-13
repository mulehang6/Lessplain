package com.lessplain.explore

import com.intellij.openapi.module.ModuleTypeManager
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.testFramework.IndexingTestUtil
import com.intellij.testFramework.PsiTestUtil
import com.lessplain.storage.sha256
import com.lessplain.tutorial.TutorialMcpFixture
import java.nio.file.Path
import kotlin.io.path.*
import kotlin.test.*
import org.junit.jupiter.api.Test

/** 由 IDEA 索引解析 Java 调用方，排除同名重载和注释里的文本。 */
class ImpactPlatformTest {
    @Test fun onlyReferencesToTheEditedOverload() {
        TutorialMcpFixture("ImpactOverloads").use { fixture ->
            val project = fixture.project
            val dir = Path.of(requireNotNull(project.basePath)).resolve("src").createDirectories()
            val pricing = """
                class Pricing {
                    static int price(int value) {
                        return value >= 100 ? value * 9 / 10 : value;
                    }
                    static int price(String value) { return 0; }
                }
            """.trimIndent()
            val cart = """
                class Cart {
                    int total() {
                        // Pricing.price(100)
                        return Pricing.price(80) + Pricing.price(100) + Pricing.price("special");
                    }
                }
            """.trimIndent()
            dir.resolve("Pricing.java").writeText(pricing)
            dir.resolve("Cart.java").writeText(cart)
            fixture.onEdt {
                val fs = LocalFileSystem.getInstance()
                val source = requireNotNull(fs.refreshAndFindFileByNioFile(dir))
                source.refresh(false, true)
                val type = ModuleTypeManager.getInstance().findByID("JAVA_MODULE")
                val module = PsiTestUtil.addModule(project, type, "checkout", source)
                PsiTestUtil.addSourceRoot(module, source)
            }
            IndexingTestUtil.waitUntilIndexesAreReady(project)
            val file = Snapshot("src/Pricing.java", pricing.replace(">=", ">"), pricing, Versions("a", "b"))
            val change = Change(file, Hunk(3, 1, 3, 1), listOf("gate"))
            val calls = directCallers(project, change)
            assertEquals(listOf(cart.indexOf("price(80)"), cart.lastIndexOf("price(100)")), calls.map { it.offset })
            assertTrue(calls.all { it.path == "src/Cart.java" && it.line == 4 && it.version == sha256(cart) })
            callerLocation(project, calls.last())
            assertFailsWith<IllegalArgumentException> { callerLocation(project, calls.first().copy(version = "stale")) }
            assertFailsWith<IllegalArgumentException> { directCallers(project, change.copy(file = file.copy(after = pricing + " "))) }
        }
    }
}
