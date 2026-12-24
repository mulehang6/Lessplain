package com.lessplain.explore.changes

import com.lessplain.model.GraphNode
import com.lessplain.model.SourceAnchor
import com.lessplain.model.UnderstandingGraph
import com.lessplain.storage.sha256
import java.nio.file.Path
import kotlin.io.path.*
import kotlin.test.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class RevisionDiffTest {
    @Test fun nestedProjectHandlesLiteralFileNamesAdditionsAndDeletions(@TempDir root: Path) {
        fun git(vararg args: String) {
            val process = ProcessBuilder("git", "-c", "user.name=Test", "-c", "user.email=test@example.invalid",
                "-c", "commit.gpgsign=false", *args).directory(root.toFile()).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().use { it.readText() }
            assertEquals(0, process.waitFor(), output)
        }
        val project = root.resolve("子项目").createDirectory()
        val oldPath = "old [fee].kt"
        val newPath = "新 [费率].kt"
        val content = "val fee = 5\n"
        git("init", "-q")
        project.resolve(oldPath).writeText(content)
        project.resolve("unchanged.kt").writeText(content)
        git("add", ".")
        git("commit", "-qm", "before")
        project.resolve(oldPath).moveTo(project.resolve(newPath))
        root.resolve("outside.kt").writeText(content)
        git("add", "-A")
        git("commit", "-qm", "after")

        val paths = listOf(newPath, "unchanged.kt", oldPath, "missing.kt")
        val graph = UnderstandingGraph(paths.map { path ->
            GraphNode(path, path, anchor = SourceAnchor(path, null, "val fee = 5", sha256(content)))
        }, emptyList())
        git("branch", "专题/费用", "HEAD~1")
        git("tag", "专题/费用", "HEAD")
        val git = RevisionDiff(project)
        val options = git.choices()
        val sameName = options.filter { it.display == "专题/费用" }
        assertEquals(2, sameName.size)
        assertEquals(setOf(git.resolve("HEAD~1"), git.resolve("HEAD")), sameName.map { git.resolve(it.ref) }.toSet())
        assertTrue(options.any { it.description == "after" && it.ref == git.resolve("HEAD") })
        assertFailsWith<IllegalArgumentException> { git.resolve("--help") }
        val overview = UnderstandingGraph(listOf(GraphNode("concept", "调整费率", "concept")), emptyList())
        assertTrue(git.compare(overview, "HEAD~1", "HEAD").isEmpty())
        val mixed = graph.copy(nodes = overview.nodes + graph.nodes)
        val changes = git.compare(mixed, "HEAD~1", "HEAD")
        assertEquals(listOf(newPath, oldPath), changes.map { it.file.path })
        assertEquals(listOf(listOf(newPath), listOf(oldPath)), changes.map { it.nodes })
        assertEquals("", changes.first().file.before)
        assertEquals("", changes.last().file.after)
        assertEquals(content, changes.first().file.after)
        assertEquals(content, changes.last().file.before)
        assertTrue(git.compare(graph, "HEAD", "HEAD").isEmpty())
    }
}
