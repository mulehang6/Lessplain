package com.lessplain.storage

import com.lessplain.model.UnderstandingInputException
import java.sql.Connection
import java.sql.PreparedStatement

internal sealed interface MaterialReferenceTarget

internal data class GraphReferenceTarget(val recordId: String, val nodeId: String? = null) : MaterialReferenceTarget

internal enum class TutorialReferenceKind { FOLDER, FILE, STEP }

internal data class TutorialReferenceTarget(
    val kind: TutorialReferenceKind,
    val id: String,
    val stepId: String = "",
) : MaterialReferenceTarget

/** 同一行记录同时供图节点和教程目录读取。 */
internal data class MaterialReference(val graph: GraphReferenceTarget, val tutorial: TutorialReferenceTarget)

internal fun UnderstandingRepository.materialReferences(target: GraphReferenceTarget): List<MaterialReference> =
    readMaterialReferences("graph_id=? AND node_id=?", listOf(target.recordId, target.nodeId.orEmpty()))

internal fun UnderstandingRepository.materialReferences(target: TutorialReferenceTarget): List<MaterialReference> =
    readMaterialReferences("tutorial_kind=? AND tutorial_id=? AND step_id=?", target.columns())

private fun UnderstandingRepository.readMaterialReferences(where: String, values: List<String>): List<MaterialReference> =
    connect().use { db ->
        db.prepareStatement("SELECT graph_id, node_id, tutorial_kind, tutorial_id, step_id FROM material_references WHERE $where ORDER BY rowid").use { statement ->
            statement.bind(values)
            statement.executeQuery().use { rows ->
                buildList {
                    while (rows.next()) add(MaterialReference(
                        GraphReferenceTarget(rows.getString(1), rows.getString(2).ifEmpty { null }),
                        TutorialReferenceTarget(TutorialReferenceKind.valueOf(rows.getString(3)), rows.getString(4), rows.getString(5)),
                    ))
                }
            }
        }
    }

internal fun UnderstandingRepository.addMaterialReference(reference: MaterialReference) = write { db ->
    val target = reference.graph
    val exists = if (target.nodeId == null) {
        db.prepareStatement("SELECT 1 FROM records WHERE id=?").use { statement ->
            statement.setString(1, target.recordId)
            statement.executeQuery().use { it.next() }
        }
    } else db.prepareStatement(
        "SELECT 1 FROM records r JOIN record_versions v ON v.record_id=r.id AND v.revision=r.current_revision, " +
            "json_each(v.data, '$.graph.nodes') n WHERE r.id=? AND json_extract(n.value, '$.id')=?",
    ).use { statement ->
        statement.bind(listOf(target.recordId, target.nodeId))
        statement.executeQuery().use { it.next() }
    }
    if (!exists) throw UnderstandingInputException(if (target.nodeId == null) "图已不存在" else "图节点已不存在")
    db.changeReferences("INSERT OR IGNORE INTO material_references(graph_id, node_id, tutorial_kind, tutorial_id, step_id) VALUES (?, ?, ?, ?, ?)", reference.columns())
}

internal fun UnderstandingRepository.removeMaterialReference(reference: MaterialReference) = write { db ->
    db.changeReferences("DELETE FROM material_references WHERE graph_id=? AND node_id=? AND tutorial_kind=? AND tutorial_id=? AND step_id=?", reference.columns())
}

internal fun UnderstandingRepository.graphMaterialReferences(recordId: String): List<MaterialReference> =
    readMaterialReferences("graph_id=?", listOf(recordId))

internal fun UnderstandingRepository.removeTutorialReferences(id: String) = write { db ->
    db.changeReferences("DELETE FROM material_references WHERE tutorial_kind IN ('FILE', 'STEP') AND tutorial_id=?", listOf(id))
}

internal fun UnderstandingRepository.removeTutorialFolderReferences(ids: Set<String>) = write { db ->
    ids.forEach { db.changeReferences("DELETE FROM material_references WHERE tutorial_kind='FOLDER' AND tutorial_id=?", listOf(it)) }
}

// 节点 ID 必须非空，旧表中的空字符串专用于整图范围。
private fun MaterialReference.columns() = listOf(graph.recordId, graph.nodeId.orEmpty()) + tutorial.columns()
private fun TutorialReferenceTarget.columns() = listOf(kind.name, id, stepId)

private fun PreparedStatement.bind(values: List<String>) {
    values.forEachIndexed { index, value -> setString(index + 1, value) }
}

private fun Connection.changeReferences(sql: String, values: List<String>) {
    prepareStatement(sql).use { statement -> statement.bind(values); statement.executeUpdate() }
}
