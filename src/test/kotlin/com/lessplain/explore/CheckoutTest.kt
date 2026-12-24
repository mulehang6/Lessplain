package com.lessplain.explore

import com.lessplain.explore.changes.Caller
import com.lessplain.explore.changes.ReviewNote
import com.lessplain.explore.changes.RevisionDiff
import com.lessplain.explore.changes.excerpt
import com.lessplain.explore.changes.inScope
import com.lessplain.explore.changes.key
import com.lessplain.explore.changes.prioritize
import com.lessplain.explore.changes.reviews
import com.lessplain.explore.changes.saveReview
import com.lessplain.explore.changes.uniqueCallers
import com.lessplain.explore.materials.importCandidates
import com.lessplain.storage.*
import com.lessplain.storage.records.deleteRootRecord
import com.lessplain.storage.search.sourceRecords
import java.nio.file.Path
import kotlin.io.path.*
import kotlin.test.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class CheckoutTest {
    @Test fun gitDiffScopesAndReview(@TempDir root: Path) {
        val case = CheckoutCase(root)
        case.prepare()
        val changes = case.compare()
        assertEquals(setOf("gate", "paid"), changes.flatMap { it.nodes }.toSet())
        assertEquals(2, changes.inScope(false).size)
        val other = changes.inScope(true).single()
        assertEquals("pricing.py", other.file.path)
        assertContains(other.summary, "RECEIPT_WIDTH")
        val diff = changes.inScope(false).single { it.file.path == "pricing.py" }
        assertEquals(2, diff.hunk.new)
        assertTrue(diff.summary.contains(">="))
        assertFalse(diff.excerpt().before.contains("RECEIPT_WIDTH"))
        assertFalse(diff.excerpt().after.contains("RECEIPT_WIDTH"))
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
            assertEquals(case.record.id, db.sourceRecords(setOf(diff.file.path),
                setOf(diff.file.oldVersion, diff.file.newVersion)).single().id)
            assertTrue(db.sourceRecords(setOf(diff.file.path), setOf("unknown")).isEmpty())
            db.saveReview(note)
            assertEquals(note, db.reviews(case.record.id, diff).single())
            assertTrue(db.reviews(case.record.id, changes.first()).isEmpty())
            db.deleteRootRecord(case.record.id)
            assertTrue(db.reviews(case.record.id, diff).isEmpty())
        }
    }
}
