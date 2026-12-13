package com.lessplain.explore

import com.lessplain.storage.*
import java.nio.file.Path
import kotlin.io.path.*
import kotlin.test.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class CheckoutTest {
    @Test fun pythonTraceGitDiffAndReview(@TempDir root: Path) {
        val case = CheckoutCase(root)
        case.prepare()
        val json = case.trace()
        val run = case.record.parseRun(json)
        assertEquals(3, run.counts()["gate"])
        assertEquals(listOf("80", "100", "120"), run.events.filter { it.at.node == "gate" }.map { it.values["amount"] })
        assertEquals(listOf("no", "yes", "yes"), run.events.map { it.at.node }.filter { it in setOf("yes", "no") })
        assertEquals("278", run.events.last().values["total"])
        assertFails { case.record.copy(revision = 2).parseRun(json) }
        assertFails { case.record.parseRun(json.replace("pricing.py", "another.py")) }
        val changes = case.compare()
        assertEquals(setOf("gate", "paid"), changes.flatMap { it.nodes }.toSet())
        assertEquals(2, changes.inScope(false).size)
        val other = changes.inScope(true).single()
        assertEquals("pricing.py", other.file.path)
        assertContains(other.summary, "RECEIPT_WIDTH")
        val diff = changes.inScope(false).single { it.file.path == "pricing.py" }
        assertEquals(2, diff.hunk.new)
        assertTrue(diff.summary.contains(">="))
        val git = RevisionDiff(root)
        assertFails { git.resolve("--help") }
        assertFails { git.contents(diff.file.versions.head, "../secret.txt") }
        val ua = """{"project":{"gitCommitHash":"${diff.file.versions.head}"},"nodes":[
            {"id":"rule","name":"discount","filePath":"pricing.py","lineRange":[1,4]}]}"""
        val version = sha256(root.resolve("pricing.py").readText())
        assertEquals(1, importCandidates(ua, git) { mapOf("pricing.py" to version) }.size)
        assertTrue(importCandidates(ua, git) { mapOf("pricing.py" to "drift") }.isEmpty())
        val caller = Caller("discount", "cart.py", 6, 7, sha256(root.resolve("cart.py").readText()), "rate = discount(amount)")
        assertEquals(listOf(caller), uniqueCallers(listOf(caller, caller)))
        val versions = mapOf("cart.py" to caller.version, "pricing.py" to version)
        val note = ReviewNote(case.record.id, 1, diff.key(), "人工核验", "100 元时九折", versions, caller, 1L)
        assertFalse(note.valid(1, versions + ("cart.py" to "changed")))
        assertFalse(note.valid(2, versions))
        val fresh = prioritize(diff, case.record, listOf(note), versions)
        val stale = prioritize(diff, case.record, listOf(note), versions + ("cart.py" to "changed"))
        assertTrue(stale.rank > fresh.rank)
        assertContains(fresh.reasons, "分支条件")
        assertContains(fresh.reasons, "未核验")
        assertContains(stale.reasons, "旧依据待核验")
        UnderstandingRepository(root).use { db ->
            db.write { db.insertRecord(it, case.record) }
            db.saveReview(note)
            assertEquals(note, db.reviews(case.record.id, diff).single())
            assertTrue(db.reviews(case.record.id, changes.first()).isEmpty())
            db.deleteRootRecord(case.record.id)
            assertTrue(db.reviews(case.record.id, diff).isEmpty())
        }
    }
}
