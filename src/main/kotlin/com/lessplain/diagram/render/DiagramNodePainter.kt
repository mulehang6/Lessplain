package com.lessplain.diagram.render

import com.lessplain.diagram.geometry.DiagramNodeGeometry
import com.lessplain.diagram.geometry.DiagramTextMetrics
import com.lessplain.diagram.geometry.PlacedNode
import com.lessplain.diagram.geometry.UnderstandingGraphLayout
import com.lessplain.ui.components.UnderstandingControlPainter
import com.lessplain.ui.components.UnderstandingUiStyle
import java.awt.BasicStroke
import java.awt.Graphics2D
import java.awt.geom.Rectangle2D
import kotlin.math.sin

/** 根图与追问画布共用节点外观和悬停动作。 */
internal object DiagramNodePainter {
    private val focusBorder get() = UnderstandingUiStyle.graphSelection
    private val focusHalo get() = UnderstandingUiStyle.graphSelectionHalo
    private val textColor get() = UnderstandingUiStyle.foreground
    private val startFill get() = UnderstandingUiStyle.focusSurface

    fun copyBounds(node: Rectangle2D.Double): Rectangle2D.Double =
        Rectangle2D.Double(node.x + 8, node.maxY + 8, 28.0, 28.0)

    fun questionBounds(node: Rectangle2D.Double): Rectangle2D.Double =
        Rectangle2D.Double(node.x + 40, node.maxY + 8, 28.0, 28.0)

    fun noteBounds(node: Rectangle2D.Double): Rectangle2D.Double =
        Rectangle2D.Double(node.maxX - 20, node.y - 14, 28.0, 28.0)

    fun expansionBounds(node: Rectangle2D.Double): Rectangle2D.Double =
        Rectangle2D.Double(node.maxX - 20, node.maxY - 14, 28.0, 28.0)

    fun detailBounds(node: Rectangle2D.Double): Rectangle2D.Double =
        Rectangle2D.Double(node.x + 8, node.y - 14, 28.0, 28.0)

    fun paint(
        g: Graphics2D,
        layout: UnderstandingGraphLayout,
        focused: String?,
        hovered: String?,
        questionCounts: Map<String, Int>,
        pendingNoteCounts: Map<String, Int>,
        startIds: Set<String>,
        endIds: Set<String>,
        choiceTargets: Set<String> = emptySet(),
        choicePhase: Float = 0f,
        copiedNodeId: String? = null,
        visible: Rectangle2D? = null,
        branchIds: Set<String> = emptySet(),
        draftNoteNodes: Set<String> = emptySet(),
        focusedChoice: String? = null,
        hoveredAction: DiagramNodeAction? = null,
        actions: DiagramActionAvailability = DiagramActionAvailability(),
        detailNodes: Set<String> = emptySet(),
        expanded: com.lessplain.diagram.detail.FanContent? = null,
        expansionNodes: Set<String> = emptySet(),
        existingChildren: Set<String> = emptySet(),
    ) {
        expanded?.paint(g)
        val defaultFont = DiagramTextMetrics.font()
        val nodeFill = UnderstandingUiStyle.node
        val nodeBorder = UnderstandingUiStyle.nodeBorder
        val shadow = UnderstandingUiStyle.nodeShadow
        val arc = UnderstandingUiStyle.NODE_ARC
        layout.nodes.values.forEach { placed ->
            if (placed.bounds.isEmpty) return@forEach
            val bounds = placed.bounds
            val id = placed.node.id
            if (visible != null && !visible.intersects(bounds.x - 24, bounds.y - 24,
                    bounds.width + 48, bounds.height + 68)) return@forEach
            g.font = placed.font ?: defaultFont
            val current = id == focused
            val preview = id == focusedChoice && !current
            g.color = shadow
            g.fillRoundRect(bounds.x.toInt(), bounds.y.toInt() + 2, bounds.width.toInt(), bounds.height.toInt(), arc, arc)
            if (current || (id == hovered && !preview)) {
                g.color = if (current) focusHalo else UnderstandingUiStyle.alpha(UnderstandingUiStyle.nodeHoverBorder, 36)
                g.stroke = BasicStroke(if (current) 4f else 2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                g.drawRoundRect(bounds.x.toInt() - 2, bounds.y.toInt() - 2,
                    bounds.width.toInt() + 4, bounds.height.toInt() + 4,
                    arc + 4, arc + 4)
            }
            if (id in choiceTargets) {
                val alpha = (90 + 120 * ((sin(choicePhase.toDouble()) + 1) / 2)).toInt()
                g.color = UnderstandingUiStyle.alpha(UnderstandingUiStyle.warning, alpha)
                g.stroke = BasicStroke(4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                g.drawRoundRect(bounds.x.toInt() - 3, bounds.y.toInt() - 3,
                    bounds.width.toInt() + 6, bounds.height.toInt() + 6, 18, 18)
            }
            g.color = when (id) { in startIds -> startFill
                in endIds -> DiagramNodeSemantics.endFill(placed.node.endOutcome)
                focused, focusedChoice -> UnderstandingUiStyle.graphSelectionSurface
                else -> nodeFill }
            g.fillRoundRect(bounds.x.toInt(), bounds.y.toInt(), bounds.width.toInt(), bounds.height.toInt(),
                arc, arc)
            g.color = when {
                current || preview -> focusBorder
                id in endIds -> DiagramNodeSemantics.endBorder(placed.node.endOutcome)
                id in startIds -> UnderstandingUiStyle.accent
                id == hovered -> UnderstandingUiStyle.nodeHoverBorder
                else -> nodeBorder
            }
            g.stroke = if (preview) BasicStroke(2f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND,
                10f, floatArrayOf(6f, 4f), 0f)
            else BasicStroke(if (current || id in startIds) 2f else 1f)
            g.drawRoundRect(bounds.x.toInt(), bounds.y.toInt(), bounds.width.toInt(), bounds.height.toInt(),
                arc, arc)
            g.color = textColor
            // 展开时按最终宽度断行，再随节点缩放，避免文字在窄过渡帧中挤成一列。
            if (placed.reveal < 1.0) {
                val frame = g.create() as Graphics2D
                try {
                    frame.translate(bounds.x, bounds.y)
                    frame.scale(placed.reveal, placed.reveal)
                    val full = Rectangle2D.Double(0.0, 0.0, bounds.width / placed.reveal, bounds.height / placed.reveal)
                    paintLabel(frame, placed.copy(bounds = full), id in branchIds)
                } finally { frame.dispose() }
                return@forEach
            }
            paintLabel(g, placed, id in branchIds)
            if (id in detailNodes && (current || id == hovered)) {
                paintAction(g, detailBounds(bounds), GraphControlIconKind.DETAILS, hoveredAction == DiagramNodeAction.DETAILS)
            }
            if (id == hovered || id == copiedNodeId) {
                if (actions.copy) paintAction(g, copyBounds(bounds),
                    if (id == copiedNodeId) GraphControlIconKind.COPIED else GraphControlIconKind.COPY,
                    id == hovered && hoveredAction == DiagramNodeAction.COPY)
                if (actions.questions && id == hovered && (questionCounts[id] ?: 0) > 0) {
                    paintAction(g, questionBounds(bounds), GraphControlIconKind.QUESTIONS,
                        hoveredAction == DiagramNodeAction.QUESTIONS)
                }
            }
            if (id in existingChildren || (id == hovered && id in expansionNodes)) {
                paintAction(g, expansionBounds(bounds),
                    if (id in existingChildren) GraphControlIconKind.SUBGRAPH else GraphControlIconKind.REQUEST,
                    id == hovered && hoveredAction == DiagramNodeAction.EXPAND)
            }
            val hasNote = (pendingNoteCounts[id] ?: 0) > 0 || id in draftNoteNodes
            if (hasNote && actions.openNote || !hasNote && id == hovered && actions.addNote) {
                paintAction(g, noteBounds(bounds),
                    if (hasNote) GraphControlIconKind.NOTE else GraphControlIconKind.COMMENT,
                    id == hovered && hoveredAction == DiagramNodeAction.NOTE)
            }
        }
    }

    private fun paintAction(g: Graphics2D, bounds: Rectangle2D.Double, kind: GraphControlIconKind, hovered: Boolean) {
        UnderstandingControlPainter.paintBackground(g, bounds, hovered = hovered)
        val icon = GraphControlIcon(kind)
        icon.paintIcon(null, g, (bounds.centerX - icon.iconWidth / 2.0).toInt(),
            (bounds.centerY - icon.iconHeight / 2.0).toInt())
    }

    private fun paintLabel(g: Graphics2D, placed: PlacedNode, branch: Boolean) {
        val metrics = g.fontMetrics
        val inset = DiagramNodeGeometry.textInset(g.font, branch)
        val maxWidth = placed.bounds.width.toInt() - 24 - inset
        val lines = DiagramTextMetrics.lines(placed.node.label, maxWidth, g.font)
        // 节点在布局时已为全文预留高度，不以固定行数截断内容。
        val startY = placed.bounds.y + 14 + metrics.ascent
        if (branch) DiagramNodeSemantics.paintBranch(g,
            DiagramNodeGeometry.iconBounds(placed.bounds, g.font, metrics.ascent, metrics.descent))
        lines.forEachIndexed { index, text ->
            g.drawString(text, (placed.bounds.x + 12 + inset).toFloat(), (startY + index * metrics.height).toFloat())
        }
    }
}
