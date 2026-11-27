package com.lessplain.storage

import com.lessplain.core.UnderstandingCore
import com.lessplain.model.GraphNode
import com.lessplain.model.UnderstandingGraph
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class MaterialReferencesTest {
    @TempDir lateinit var root: Path

    @Test fun `one persistent link can be read and removed in either direction`() {
        val target: GraphReferenceTarget
        val folder = TutorialReferenceTarget(TutorialReferenceKind.FOLDER, "folder_intro")
        val file = TutorialReferenceTarget(TutorialReferenceKind.FILE, "tut_query")
        val step = TutorialReferenceTarget(TutorialReferenceKind.STEP, "tut_query", "prepare")
        UnderstandingRepository(root).use { repository ->
            val graph = UnderstandingCore(repository).present(4, "links", "请求流程",
                UnderstandingGraph(listOf(GraphNode("prepare", "准备")), emptyList()), "root")
            target = GraphReferenceTarget(graph.id, "prepare")
            val relations = listOf(folder, file, step).map { MaterialReference(target, it) }
            relations.forEach {
                repository.addMaterialReference(it)
                repository.addMaterialReference(it)
                assertEquals(listOf(it), repository.materialReferences(it.tutorial))
            }
            assertEquals(relations, repository.materialReferences(target))
            assertEquals(relations, repository.graphMaterialReferences(graph.id))
            val whole = MaterialReference(GraphReferenceTarget(graph.id), file)
            repository.addMaterialReference(whole)
            repository.addMaterialReference(whole)
            assertEquals(listOf(whole), repository.materialReferences(whole.graph))
            assertEquals(listOf(whole.graph, target).toSet(), repository.materialReferences(file).map { it.graph }.toSet())
            assertFailsWith<IllegalArgumentException> {
                repository.addMaterialReference(MaterialReference(target.copy(nodeId = "missing"), step))
            }
        }
        UnderstandingRepository(root).use { repository ->
            val link = repository.materialReferences(step).single()
            assertEquals(target, link.graph)
            repository.removeMaterialReference(link)
            assertTrue(repository.materialReferences(step).isEmpty())
            assertEquals(listOf(folder, file), repository.materialReferences(target).map { it.tutorial })
            repository.removeMaterialReference(repository.materialReferences(folder).single())
            assertTrue(repository.materialReferences(folder).isEmpty())
            assertEquals(listOf(file), repository.materialReferences(target).map { it.tutorial })
            assertEquals(listOf(file), repository.materialReferences(GraphReferenceTarget(target.recordId)).map { it.tutorial })
            repository.deleteRootRecord(target.recordId, 1)
            assertTrue(repository.materialReferences(file).isEmpty())
        }
    }
}
