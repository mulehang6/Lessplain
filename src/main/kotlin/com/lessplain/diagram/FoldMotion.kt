package com.lessplain.diagram

import com.lessplain.diagram.geometry.PlacedCluster
import java.awt.AlphaComposite
import java.awt.Graphics2D
import java.awt.Rectangle
import javax.swing.Timer

/** 只缩放分组内的画面，保留原框与外部端口。快速反向操作从当前比例继续。 */
internal class FoldMotion(private val diagram: UnderstandingDiagram) {
    private class Change(val start: Float, val end: Float, val time: Long = System.nanoTime()) {
        fun fraction() = ((System.nanoTime() - time) / 190_000_000f).coerceIn(0f, 1f)
        fun value(): Float {
            val t = fraction()
            return start + (end - start) * t * t * (3 - 2 * t)
        }
    }

    private val changes = mutableMapOf<String, Change>()
    private val timer = Timer(16) {
        changes.values.removeIf { it.fraction() >= 1f }
        if (changes.isEmpty() || !diagram.isShowing) stop()
        diagram.repaint()
    }

    val active get() = changes.isNotEmpty()
    fun moving(id: String) = id in changes

    fun change(cluster: PlacedCluster, collapse: Boolean) {
        if (!diagram.isShowing || diagram.disposed || java.lang.Boolean.getBoolean("lessplain.reduceMotion") ||
            diagram.layout.nodes.size > 150 || diagram.layout.edges.size > 240) return
        val end = if (collapse) 1f else 0f
        changes[cluster.id] = Change(changes[cluster.id]?.value() ?: (1f - end), end)
        timer.start()
    }

    /** 只重画画布内容，不递归绘制当前遮罩、浮层或小地图。返回摘要的不透明度。 */
    fun paint(g: Graphics2D, area: Rectangle, id: String): Float {
        val amount = changes[id]?.value() ?: return 1f
        val scale = 1.0 - amount * 0.86
        val frame = g.create() as Graphics2D
        try {
            frame.translate(area.centerX, area.centerY)
            frame.scale(scale, scale)
            frame.translate(-area.centerX, -area.centerY)
            frame.clip(area)
            frame.composite = AlphaComposite.SrcOver.derive(1f - amount)
            diagram.paintDiagram(frame, 0f)
        } finally {
            frame.dispose()
        }
        return amount
    }

    fun stop() {
        timer.stop()
        changes.clear()
    }
}
