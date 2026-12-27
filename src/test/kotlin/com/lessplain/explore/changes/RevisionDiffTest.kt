package com.lessplain.explore.changes

import com.lessplain.explore.materials.importCandidates
import com.lessplain.model.GraphBasis
import com.lessplain.model.SourceAnchor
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
        val git = RevisionDiff(project)
        val base = git.resolve("HEAD")
        project.resolve(oldPath).moveTo(project.resolve(newPath))
        root.resolve("outside.kt").writeText(content)
        git("add", "-A")
        git("commit", "-qm", "after")

        val head = git.resolve("HEAD")
        val sources = ComparisonSources(project, GraphBasis("comparison", 0, base = base, head = head))
        fun anchor(path: String) = SourceAnchor(path, null, "val fee = 5", sha256(content))
        val added = sources.focus(anchor(newPath))
        val removed = sources.focus(anchor(oldPath))
        assertFalse(added.location.oldSide)
        assertTrue(removed.location.oldSide)
        assertEquals("", added.file.before)
        assertEquals(content, added.file.after)
        assertEquals(content, removed.file.before)
        assertEquals("", removed.file.after)
        assertFalse(sources.focus(anchor("unchanged.kt")).location.oldSide)
        assertNotNull(sources.issue(anchor("missing.kt")))
        assertFailsWith<IllegalArgumentException> { git.resolve("--help") }
        assertFailsWith<IllegalArgumentException> { git.contents(head, "../outside.kt") }

        val ua = """{"project":{"gitCommitHash":"$head"},"nodes":[
            {"id":"rule","name":"fee","filePath":"$newPath","lineRange":[1,1]}]}"""
        assertEquals(1, importCandidates(ua, git) { mapOf(newPath to sha256(content)) }.size)
        assertTrue(importCandidates(ua, git) { mapOf(newPath to "drift") }.isEmpty())
    }
}
