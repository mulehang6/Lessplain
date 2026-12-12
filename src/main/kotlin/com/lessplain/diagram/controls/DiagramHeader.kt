package com.lessplain.diagram.controls

import com.intellij.icons.AllIcons
import com.intellij.openapi.util.text.HtmlChunk
import com.intellij.util.ui.JBUI
import com.lessplain.diagram.geometry.DiagramTextMetrics
import com.lessplain.diagram.render.GraphControlIcon
import com.lessplain.diagram.render.GraphControlIconKind
import com.lessplain.ui.components.UnderstandingUiStyle
import java.awt.Cursor
import java.awt.Font
import java.awt.Point
import java.awt.Rectangle
import java.awt.event.ActionEvent
import java.awt.event.FocusAdapter
import java.awt.event.FocusEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.AbstractAction
import javax.swing.JButton
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.KeyStroke
import javax.swing.SwingUtilities

/** 紧凑的视口覆盖层，仅标题和相邻编辑入口接收指针输入。 */
internal class DiagramHeader(title: String) : JPanel(null), AutoCloseable {
    internal val label = JLabel()
    internal val editButton: JButton = DiagramIconButton(AllIcons.Actions.Edit).apply {
        toolTipText = HtmlChunk.text("编辑标题").toString()
        accessibleContext.accessibleName = "编辑标题"
        border = JBUI.Borders.empty(2)
        isContentAreaFilled = false
        isBorderPainted = false
        isOpaque = false
        isVisible = false
    }
    internal val questionButton = DiagramIconButton(com.lessplain.ui.questions.QuestionBubbleIcon).apply {
        toolTipText = HtmlChunk.text("查看原始提问").toString()
        accessibleContext.accessibleName = "查看原始提问"
        border = JBUI.Borders.empty(2); isContentAreaFilled = false; isBorderPainted = false; isOpaque = false; isVisible = false
    }
    internal val referenceButton = DiagramIconButton(GraphControlIcon(GraphControlIconKind.REFERENCE)).apply {
        toolTipText = HtmlChunk.text("教程引用…").toString()
        accessibleContext.accessibleName = "教程引用"
        border = JBUI.Borders.empty(2)
        isContentAreaFilled = false
        isBorderPainted = false
        isOpaque = false
        isVisible = false
    }
    private var reference: (() -> Unit)? = null
    private val referenceAction = java.awt.event.ActionListener { reference?.invoke() }
    private var question: (() -> Unit)? = null
    private val questionAction = java.awt.event.ActionListener { question?.invoke() }
    private val displayTitle = title.replace(Regex("\\s+"), " ")
    private var edit: (() -> Unit)? = null
    private var hovered = false
    private var focusWithin = false
    private var hasIconSpace = false
    private var closed = false
    private val editAction = java.awt.event.ActionListener { edit?.invoke() }
    private val pointer = object : MouseAdapter() {
        override fun mouseEntered(e: MouseEvent) {
            if (e.component !== this@DiagramHeader || hovered) {
                hovered = true
                refreshEdit()
            }
        }
        override fun mouseExited(e: MouseEvent) {
            hovered = contains(SwingUtilities.convertPoint(e.component, e.point, this@DiagramHeader))
            refreshEdit()
        }
        override fun mousePressed(e: MouseEvent) {
            if (e.button == MouseEvent.BUTTON1 && e.component != editButton && e.component != questionButton && e.component != referenceButton) {
                requestFocusInWindow(FocusEvent.Cause.MOUSE_EVENT)
            }
        }
        override fun mouseClicked(e: MouseEvent) {
            if (e.button == MouseEvent.BUTTON1 && e.clickCount == 2 && e.component != editButton && e.component != questionButton && e.component != referenceButton) edit?.invoke()
        }
    }
    private val focus = object : FocusAdapter() {
        override fun focusGained(e: FocusEvent) {
            val keyboardTraversal = when (e.cause) {
                FocusEvent.Cause.TRAVERSAL, FocusEvent.Cause.TRAVERSAL_FORWARD, FocusEvent.Cause.TRAVERSAL_BACKWARD,
                FocusEvent.Cause.TRAVERSAL_UP, FocusEvent.Cause.TRAVERSAL_DOWN -> true
                else -> false
            }
            focusWithin = keyboardTraversal || (focusWithin && isHeaderControl(e.oppositeComponent))
            refreshEdit()
        }

        override fun focusLost(e: FocusEvent) {
            focusWithin = focusWithin && isHeaderControl(e.oppositeComponent)
            refreshEdit()
        }
    }

    private fun isHeaderControl(component: java.awt.Component?): Boolean =
        component === this || component === editButton || component === questionButton || component === referenceButton

    init {
        isOpaque = false
        refreshAppearance()
        label.toolTipText = HtmlChunk.text(title).toString()
        label.accessibleContext.accessibleName = title
        getAccessibleContext().accessibleName = title
        add(label)
        add(editButton); add(questionButton); add(referenceButton)
        referenceButton.addActionListener(referenceAction)
        referenceButton.addFocusListener(focus)
        questionButton.addActionListener(questionAction)
        questionButton.addFocusListener(focus)
        editButton.addActionListener(editAction)
        listOf(this, label, editButton, questionButton, referenceButton).forEach { it.addMouseListener(pointer) }
        addFocusListener(focus)
        editButton.addFocusListener(focus)
        getInputMap(WHEN_FOCUSED).put(KeyStroke.getKeyStroke("ENTER"), "activate")
        getInputMap(WHEN_FOCUSED).put(KeyStroke.getKeyStroke("F2"), "edit")
        actionMap.put("activate", object : AbstractAction() {
            override fun actionPerformed(e: ActionEvent) { (edit ?: reference)?.invoke() }
        })
        actionMap.put("edit", object : AbstractAction() {
            override fun actionPerformed(e: ActionEvent) { edit?.invoke() }
        })
    }

    fun refreshAppearance() {
        label.font = DiagramTextMetrics.font().deriveFont(Font.BOLD)
        label.foreground = UnderstandingUiStyle.foreground
        revalidate()
        repaint()
    }

    fun bindEdit(action: (() -> Unit)?): AutoCloseable {
        if (closed) return AutoCloseable { }
        edit = action
        label.cursor = if (action != null) Cursor.getPredefinedCursor(Cursor.HAND_CURSOR) else Cursor.getDefaultCursor()
        refreshEdit()
        parent?.revalidate()
        return AutoCloseable {
            if (edit === action) {
                edit = null
                label.cursor = Cursor.getDefaultCursor()
                refreshEdit()
                parent?.revalidate()
            }
        }
    }

    fun bindQuestion(action: (() -> Unit)?): AutoCloseable {
        question = action; refreshEdit(); parent?.revalidate()
        return AutoCloseable { if (question === action) { question = null; refreshEdit(); parent?.revalidate() } }
    }

    fun bindReference(action: (() -> Unit)?, description: String = "教程引用"): AutoCloseable {
        reference = action
        referenceButton.toolTipText = HtmlChunk.text(description).toString()
        referenceButton.accessibleContext.accessibleName = description
        refreshEdit()
        parent?.revalidate()
        return AutoCloseable {
            if (reference === action) {
                reference = null
                refreshEdit()
                parent?.revalidate()
            }
        }
    }

    override fun paintComponent(g: java.awt.Graphics) {
        g.color = com.lessplain.ui.components.UnderstandingUiStyle.canvas
        g.fillRoundRect(0, 0, width, height, 10, 10)
        super.paintComponent(g)
    }

    /** 与首行控件共用空间，并预留编辑入口，悬停时不移动文字。 */
    fun arrange(availableWidth: Int, controls: Rectangle, rowHeight: Int) {
        val gap = JBUI.scale(8)
        val iconSize = JBUI.scale(24)
        val start = (controls.x + controls.width + gap).coerceAtMost(availableWidth)
        val available = (availableWidth - start - JBUI.scale(12)).coerceAtLeast(0)
        val metrics = label.getFontMetrics(label.font)
        val buttons = listOfNotNull(
            questionButton.takeIf { question != null },
            referenceButton.takeIf { reference != null },
            editButton.takeIf { edit != null },
        )
        hasIconSpace = buttons.isNotEmpty() && available >= metrics.stringWidth("…") + (gap + iconSize) * buttons.size
        val reserve = if (hasIconSpace) (gap + iconSize) * buttons.size else 0
        val shown = elide(displayTitle, (available - reserve).coerceAtLeast(0))
        val textWidth = metrics.stringWidth(shown)
        val contentHeight = maxOf(metrics.height, if (hasIconSpace) iconSize else 0)
        val h = maxOf(rowHeight, contentHeight)
        setBounds(start, controls.y + (rowHeight - h) / 2, textWidth + reserve, h)
        label.text = shown
        label.setBounds(0, (h - metrics.height) / 2, textWidth, metrics.height)
        buttons.forEachIndexed { index, button -> button.setBounds(textWidth + gap + index * (gap + iconSize), (h - iconSize) / 2, iconSize, iconSize) }
        isVisible = shown.isNotEmpty()
        refreshEdit()
    }

    internal val popupAnchor: Point get() = Point(x, y + height + JBUI.scale(6))

    private fun elide(text: String, available: Int): String {
        val metrics = label.getFontMetrics(label.font)
        if (metrics.stringWidth(text) <= available) return text
        if (metrics.stringWidth("…") > available) return ""
        var short = text
        while (short.isNotEmpty() && metrics.stringWidth("$short…") > available) {
            short = short.substring(0, short.offsetByCodePoints(short.length, -1))
        }
        return "$short…"
    }

    private fun refreshEdit() {
        isFocusable = !closed && (edit != null || question != null || reference != null)
        getAccessibleContext().accessibleDescription = when {
            edit != null -> "Enter 或 F2 编辑标题"
            reference != null -> "Enter 查看教程引用"
            else -> null
        }
        val showActions = !closed && hasIconSpace && (hovered || focusWithin)
        referenceButton.isVisible = showActions && reference != null
        questionButton.isVisible = showActions && question != null
        editButton.isVisible = showActions && edit != null
        repaint()
    }

    override fun close() {
        if (closed) return
        closed = true
        edit = null; question = null; reference = null
        hovered = false
        focusWithin = false
        isFocusable = false
        refreshEdit()
        listOf(this, label, editButton, questionButton, referenceButton).forEach { it.removeMouseListener(pointer) }
        removeFocusListener(focus)
        editButton.removeFocusListener(focus)
        questionButton.removeActionListener(questionAction); questionButton.removeFocusListener(focus)
        editButton.removeActionListener(editAction)
        referenceButton.removeActionListener(referenceAction)
        referenceButton.removeFocusListener(focus)
        getInputMap(WHEN_FOCUSED).clear()
        actionMap.clear()
    }
}
