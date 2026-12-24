package com.lessplain.diagram.layout.cache

import com.lessplain.diagram.geometry.DiagramTextMetrics
import com.lessplain.diagram.geometry.LayoutDirection
import com.lessplain.diagram.geometry.PlacedCluster
import com.lessplain.diagram.geometry.PlacedEdge
import com.lessplain.diagram.geometry.PlacedNode
import com.lessplain.diagram.geometry.UnderstandingGraphLayout
import com.lessplain.diagram.geometry.structuralEdgeLabels
import com.lessplain.diagram.layout.completeGroups
import com.lessplain.model.UnderstandingGraph
import com.lessplain.model.UnderstandingRecord
import com.lessplain.model.graph.DiagramCluster
import java.awt.Font
import java.awt.geom.Path2D
import java.awt.geom.PathIterator
import java.awt.geom.Rectangle2D
import java.io.*
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.zip.CRC32
import kotlin.math.abs

/**
 * 只在后台读写初始分组布局。IDE 系统缓存中最多保留 64 个槽，每个不超过 512 KiB。
 * 文件不含节点文字、源码、标识符或锚点。任何未命中都使用常规布局。
 */
internal class ClusterLayoutSnapshots(private val directory: Path) {
    fun layout(
        record: UnderstandingRecord, direction: LayoutDirection,
        solve: () -> UnderstandingGraphLayout = { record.initialLayout(direction) },
    ): UnderstandingGraphLayout {
        val graph = record.graph
        if (record.parentId != null || graph.clusters.isEmpty() || graph.nodes.size !in 8..512 ||
            graph.edges.size > 1024) return solve()
        val groups = completeGroups(graph, record.rootClusters())
        val font = DiagramTextMetrics.font()
        val key = try { fingerprint(graph, groups, direction, font) } catch (_: IOException) { return solve() }
        val slot = (key.first().toInt() and 31) * 2 + direction.ordinal
        val file = directory.resolve("$slot.bin")
        try {
            if (Files.isRegularFile(file)) {
                val data = Files.newInputStream(file).use { it.readNBytes(MAX_SIZE + 1) }
                if (data.size in 1..MAX_SIZE) decode(data, key, graph, groups, font)?.let { return it }
            }
        } catch (_: IOException) {
            // 过期、损坏、被并发清理的缓存都可重建。
        } catch (_: IllegalArgumentException) {
            // 无效几何。
        }
        val result = solve()
        try {
            val data = encode(key, result)
            if (data.size <= MAX_SIZE) {
                Files.createDirectories(directory)
                val temp = Files.createTempFile(directory, "layout-", ".part")
                try {
                    Files.write(temp, data)
                    Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                } finally {
                    Files.deleteIfExists(temp)
                }
            }
        } catch (_: IOException) {
            // 缓存目录只读或空间不足时也能交付计算结果。
        }
        return result
    }

    /** 布局规则改变时递增版本。证据与源码不影响几何，重建时始终取当前对象。 */
    private fun fingerprint(
        graph: UnderstandingGraph, groups: List<DiagramCluster>, direction: LayoutDirection, font: Font,
    ): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        val labels = structuralEdgeLabels(graph)
        DataOutputStream(DigestOutputStream(OutputStream.nullOutputStream(), digest)).use { output ->
            with(output) {
                writeInt(VERSION)
                writeInt(direction.ordinal)
                writeUTF(font.name)
                writeInt(font.style)
                writeFloat(font.size2D)
                writeInt(graph.nodes.size)
                for (node in graph.nodes) {
                    writeUTF(node.id)
                    writeUTF(node.kind)
                    writeUTF(node.label)
                    // 同一节点的组内分支和全图分支可能不同。
                    fun dimensions(branch: Boolean) {
                        val (w, h) = DiagramTextMetrics.nodeSize(node.label, node.kind == "question", branch, font)
                        writeDouble(w)
                        writeDouble(h)
                    }
                    dimensions(false)
                    dimensions(true)
                }
                writeInt(graph.edges.size)
                for (edge in graph.edges) {
                    writeUTF(edge.id)
                    writeUTF(edge.from)
                    writeUTF(edge.to)
                    writeUTF(edge.relation)
                    writeBoolean(edge.condition.isNullOrBlank())
                    val label = labels[edge.id]
                    writeUTF(label.orEmpty())
                    if (label != null) {
                        val (w, h) = DiagramTextMetrics.edgeLabelSize(label)
                        writeDouble(w)
                        writeDouble(h)
                    }
                }
                writeInt(groups.size)
                for (group in groups) {
                    writeUTF(group.id)
                    writeUTF(group.title)
                    writeInt(group.nodeIds.size)
                    for (id in group.nodeIds) writeUTF(id)
                }
            }
        }
        return digest.digest()
    }

    private fun encode(key: ByteArray, layout: UnderstandingGraphLayout): ByteArray {
        val bytes = ByteArrayOutputStream()
        val output = DataOutputStream(bytes)
        with(output) {
            write(key)
            rectangle(layout.bounds)
            for (node in layout.nodes.values) rectangle(node.bounds)
            for (group in layout.clusters) {
                rectangle(group.bounds)
                writeDouble(group.textLayout.height)
            }
            val coordinates = DoubleArray(6)
            for (edge in layout.edges) {
                writeDouble(edge.arrowX)
                writeDouble(edge.arrowY)
                writeDouble(edge.arrowDx)
                writeDouble(edge.arrowDy)
                writeDouble(edge.labelX)
                writeDouble(edge.labelY)
                writeBoolean(edge.reserveSummary)
                writeBoolean(edge.labelBounds != null)
                edge.labelBounds?.let { rectangle(it) }
                val iterator = edge.path.getPathIterator(null)
                while (!iterator.isDone) {
                    val kind = iterator.currentSegment(coordinates)
                    writeByte(kind)
                    val count = when (kind) {
                        PathIterator.SEG_MOVETO, PathIterator.SEG_LINETO -> 2
                        PathIterator.SEG_QUADTO -> 4
                        PathIterator.SEG_CUBICTO -> 6
                        else -> throw IOException("无法缓存此类路径")
                    }
                    for (i in 0 until count) writeDouble(coordinates[i])
                    iterator.next()
                }
                writeByte(END)
            }
            writeLong(CRC32().apply { update(bytes.toByteArray()) }.value)
        }
        return bytes.toByteArray()
    }

    private fun decode(
        data: ByteArray, key: ByteArray, graph: UnderstandingGraph, groups: List<DiagramCluster>, font: Font,
    ): UnderstandingGraphLayout? {
        if (data.size < key.size + 8) return null
        val size = data.size - 8
        val checksum = DataInputStream(ByteArrayInputStream(data, size, 8)).readLong()
        if (CRC32().apply { update(data, 0, size) }.value != checksum) return null
        with(DataInputStream(ByteArrayInputStream(data, 0, size))) {
            if (!readNBytes(key.size).contentEquals(key)) return null
            val bounds = rectangle()
            val nodes = graph.nodes.associate { it.id to PlacedNode(it, rectangle(), font) }
            val clusters = groups.map {
                val group = PlacedCluster(it.id, it.title, rectangle(), it.nodeIds)
                if (group.textLayout.height != readDouble()) return null
                group
            }
            val edges = graph.edges.map { edge ->
                val x = coordinate()
                val y = coordinate()
                val dx = coordinate()
                val dy = coordinate()
                val labelX = coordinate()
                val labelY = coordinate()
                val summary = readBoolean()
                val label = if (readBoolean()) rectangle() else null
                PlacedEdge(edge, path(), x, y, dx, dy, labelX, labelY, label, summary)
            }
            if (available() != 0) return null
            return UnderstandingGraphLayout(nodes, edges, bounds, clusters)
        }
    }

    private fun DataInputStream.path(): Path2D.Double {
        val path = Path2D.Double()
        require(readUnsignedByte() == PathIterator.SEG_MOVETO)
        path.moveTo(coordinate(), coordinate())
        while (true) when (readUnsignedByte()) {
            PathIterator.SEG_LINETO -> path.lineTo(coordinate(), coordinate())
            PathIterator.SEG_QUADTO -> path.quadTo(coordinate(), coordinate(), coordinate(), coordinate())
            PathIterator.SEG_CUBICTO -> path.curveTo(coordinate(), coordinate(), coordinate(), coordinate(), coordinate(), coordinate())
            END -> return path
            else -> throw IOException("无效的布局路径")
        }
    }

    private fun DataInputStream.coordinate() = readDouble().also { require(abs(it) <= 10_000_000) }

    private fun DataInputStream.rectangle() = Rectangle2D.Double(coordinate(), coordinate(), coordinate(), coordinate())
        .also { require(it.width >= 0 && it.height >= 0) }

    private fun DataOutputStream.rectangle(box: Rectangle2D) {
        writeDouble(box.x)
        writeDouble(box.y)
        writeDouble(box.width)
        writeDouble(box.height)
    }

    private companion object {
        const val VERSION = 1
        const val MAX_SIZE = 512 * 1024
        const val END = 255
    }
}
