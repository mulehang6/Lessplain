package com.lessplain.diagram.lesson

import com.lessplain.storage.TutorialReferenceKind
import com.lessplain.storage.TutorialReferenceTarget
import com.lessplain.tutorial.catalog.CatalogItem
import com.lessplain.tutorial.catalog.TutorialOutlineEntry
import kotlin.test.*
import org.junit.jupiter.api.Test

class LinkedOutlineTest {
    private val items = listOf(
        CatalogItem("parent", null, "目录"),
        CatalogItem("folder", "parent", "阶段"),
        CatalogItem("one", "folder", "甲", "a"),
        CatalogItem("two", "folder", "乙", "b"),
        CatalogItem("other", null, "无关", "c"),
    )
    private val points = listOf(
        TutorialOutlineEntry("1", null, "开始"),
        TutorialOutlineEntry("2", null, "结束"),
        TutorialOutlineEntry("answer:q", "1", "追问"),
    )

    @Test fun folderIncludesDescendantsAndFollowsCatalogOrder() {
        val entries = linkedRows(items, listOf(TutorialReferenceTarget(TutorialReferenceKind.FOLDER, "folder"))) { points }
        val tree = LinkedOutline(entries, null)
        assertEquals(listOf("目录", "阶段", "甲", "开始", "追问", "结束", "乙"), tree.visible.map { it.title })
        assertEquals(listOf("a", "b"), tree.route.map { it.file }.distinct())
        tree.toggle(tree.visible.first())
        assertEquals(1, tree.visible.size)
        tree.select(ReadingPoint("b", "2"))
        assertTrue(tree.visible.any { it.point == tree.selected })
    }

    @Test fun singleReferenceDoesNotIncludeUnrelatedSteps() {
        val links = listOf(TutorialReferenceTarget(TutorialReferenceKind.STEP, "a", "2"))
        val tree = LinkedOutline(linkedRows(items, links) { points }, null)
        assertEquals(listOf("目录", "阶段", "甲", "结束"), tree.visible.map { it.title })
        assertEquals(listOf(ReadingPoint("a", "2")), tree.route)
        assertTrue(linkedRows(items, links) { emptyList() }.isEmpty())
    }

    @Test fun pagingPreservesAncestorsAndRevealsSelection() {
        val links = listOf(TutorialReferenceTarget(TutorialReferenceKind.FILE, "a"))
        val tree = LinkedOutline(linkedRows(items, links) {
            List(80) { TutorialOutlineEntry(it.toString(), null, "第$it") }
        }, null)
        val reached = mutableSetOf<ReadingPoint>()
        while (true) {
            assertTrue(tree.visible.size <= 13)
            reached += tree.visible.mapNotNull { it.point }
            tree.toggle(tree.visible.lastOrNull { it.pageDelta > 0 } ?: break)
        }
        assertEquals(tree.route.toSet(), reached)
        tree.select(ReadingPoint("a", "46"))
        assertTrue(tree.visible.any { it.title == "甲" })
        assertTrue(tree.visible.any { it.point == tree.selected })
    }
}
