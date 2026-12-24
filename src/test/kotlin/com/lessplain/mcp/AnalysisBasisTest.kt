package com.lessplain.mcp

import com.lessplain.core.UnderstandingCore
import com.lessplain.model.*
import com.lessplain.storage.UnderstandingRepository
import com.lessplain.storage.records.getRecordVersion
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class AnalysisBasisTest {
    @TempDir lateinit var root: Path
    private fun git(vararg args: String): String {
        val process = ProcessBuilder("git", "-c", "user.name=Test", "-c", "user.email=test@example.org", *args)
            .directory(root.toFile()).redirectErrorStream(true).start()
        val text = process.inputStream.bufferedReader().readText().trim()
        assertEquals(0, process.waitFor(), text)
        return text
    }

    @Test fun workspaceAndExplicitRevisionsStaySeparate() {
        val noGit = sampleBasis(root, null)
        assertNull(noGit.commit)
        assertNull(noGit.dirty)
        val isolated = Files.createTempDirectory(root, "empty")
        git("init", "-q", isolated.toString())
        assertNull(sampleBasis(isolated, null).commit)
        git("init", "-q")
        Files.writeString(root.resolve("main.txt"), "a")
        git("add", "main.txt")
        git("commit", "-qm", "initial")
        val a = git("rev-parse", "HEAD")
        // 独立子仓库会被 Git 视作未跟踪目录。只采样当前项目。
        val project = Files.createDirectory(root.resolve("module"))
        Files.writeString(project.resolve("App.txt"), "b")
        git("add", "module")
        git("commit", "-qm", "new")
        val b = git("rev-parse", "HEAD")
        assertEquals(false, sampleBasis(project, null).dirty)
        assertEquals(true, sampleBasis(project, null) { true }.dirty)
        Files.writeString(project.resolve("App.txt"), "changed")
        val workspace = sampleBasis(project, null)
        assertEquals(b, workspace.commit)
        assertEquals(true, workspace.dirty)
        val comparison = sampleBasis(project, BasisInput("comparison", base = a, head = b))
        assertNull(comparison.dirty)
        assertEquals(a, comparison.base)
        assertEquals(b, comparison.head)
        assertEquals(a, sampleBasis(project, BasisInput("commit", commit = a)).commit)
        assertFailsWith<GraphInputProblem> { sampleBasis(project, BasisInput("commit", commit = "HEAD")) }
        val id = UnderstandingRepository(project).use { repository ->
            val core = UnderstandingCore(repository)
            val graph = UnderstandingGraph(listOf(GraphNode("n", "读取", "concept")), emptyList())
            val record = core.present(4, "first", "入口", graph, "root", basis = workspace)
            assertEquals(record, core.present(4, "first", "入口", graph, "root", basis = workspace.copy(dirty = false)))
            core.revise(4, "second", "入口", graph, record.id, 1, basis = comparison)
            record.id
        }
        Files.writeString(project.resolve("App.txt"), "b")
        assertEquals(false, sampleBasis(project, null).dirty)
        UnderstandingRepository(project).use { repository ->
            assertEquals(workspace, repository.getRecordVersion(id, 1)?.basis)
            assertEquals(comparison, repository.getRecord(id).basis)
        }
    }
}
