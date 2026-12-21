package com.lessplain.explore

import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.JBUI
import com.lessplain.ide.uiRead
import com.lessplain.ui.components.UnderstandingUiStyle as Theme
import java.awt.*
import java.awt.event.*
import javax.swing.*
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener

/** 原生阅读面板共用的输入、按钮与列表行为。 */
internal fun JTextField.onText(change: () -> Unit) {
    document.addDocumentListener(object : DocumentListener {
        override fun insertUpdate(e: DocumentEvent) = change()
        override fun removeUpdate(e: DocumentEvent) = change()
        override fun changedUpdate(e: DocumentEvent) = change()
    })
}

internal enum class DockStyle { ACTION, TAB, MODE }

internal fun button(
    text: String, icon: Icon? = null, style: DockStyle = DockStyle.ACTION, action: () -> Unit,
) = object : JButton(text, icon) {
    private var rollover = 0f
    private val fade = Timer(16) { event ->
        val target = if (model.isRollover) 1f else 0f
        rollover = (rollover + if (target > rollover) 0.16f else -0.16f).coerceIn(0f, 1f)
        if (rollover == target || !isShowing) (event.source as Timer).stop()
        repaint()
    }

    init {
        isRolloverEnabled = true
        model.addChangeListener {
            val target = if (model.isRollover) 1f else 0f
            if (!isShowing || java.lang.Boolean.getBoolean("lessplain.reduceMotion")) {
                fade.stop()
                rollover = target
            } else if (rollover != target) fade.start() else fade.stop()
        }
        isOpaque = false
        isContentAreaFilled = false
        isBorderPainted = false
        border = JBUI.Borders.empty(5, 7)
        toolTipText = text
        getAccessibleContext().accessibleName = text
        cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        addActionListener { uiRead(action) }
    }

    override fun removeNotify() {
        fade.stop()
        rollover = 0f
        super.removeNotify()
    }

    override fun paintComponent(g: Graphics) {
        val gg = g.create() as Graphics2D
        try {
            gg.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            val selectedMode = isSelected && style == DockStyle.MODE
            gg.color = when {
                model.isPressed -> Theme.controlPressed
                selectedMode -> Theme.node
                else -> Theme.controlHover
            }
            if (!selectedMode && !model.isPressed && !isFocusOwner)
                gg.composite = AlphaComposite.SrcOver.derive(rollover)
            val inset = JBUI.scale(2)
            val arc = Theme.CONTROL_ARC
            gg.fillRoundRect(inset, inset, width - 2 * inset, height - 2 * inset, arc, arc)
            gg.composite = AlphaComposite.SrcOver
            if (selectedMode) {
                gg.color = Theme.nodeBorder
                gg.drawRoundRect(inset, inset, width - 2 * inset - 1, height - 2 * inset - 1, arc, arc)
            }
            if (isSelected && style == DockStyle.TAB) {
                gg.color = Theme.accent
                gg.fillRoundRect(2 * inset, height - inset, width - 4 * inset, inset, inset, inset)
            }
            if (isFocusOwner) {
                gg.color = Theme.accent
                gg.drawRoundRect(0, 0, width - 1, height - 1, Theme.CONTROL_ARC, Theme.CONTROL_ARC)
            }
        } finally {
            gg.dispose()
        }
        super.paintComponent(g)
    }
}

internal fun buttons(vararg controls: Component) = DockButtons(controls.toList())

internal fun row(fill: Component, vararg controls: Component) = object : JPanel(null) {
    private val actions = buttons(*controls)
    init {
        add(fill)
        add(actions)
    }

    override fun getPreferredSize() = Dimension(JBUI.scale(240),
        maxOf(fill.preferredSize.height, actions.preferredSize.height))

    override fun doLayout() {
        val minimum = minOf(width / 3, JBUI.scale(100))
        val w = actions.preferredSize.width.coerceAtMost((width - minimum).coerceAtLeast(0))
        fill.setBounds(0, 0, (width - w - 4).coerceAtLeast(0), height)
        actions.setBounds(width - w, 0, w, height)
    }
}

internal fun label(text: String) = JLabel().apply {
    putClientProperty("html.disable", true)
    this.text = text
    toolTipText = com.intellij.openapi.util.text.HtmlChunk.text(text).toString()
    border = JBUI.Borders.empty(4, 6)
}

internal fun rows(model: DefaultListModel<String>) = JBList(model).apply {
    selectionMode = ListSelectionModel.SINGLE_SELECTION
    visibleRowCount = 3
    fixedCellHeight = JBUI.scale(26)
    cellRenderer = object : DefaultListCellRenderer() {
        init { putClientProperty("html.disable", true) }
        override fun getListCellRendererComponent(list: JList<*>, value: Any?, index: Int, selected: Boolean, focus: Boolean): Component {
            super.getListCellRendererComponent(list, value, index, selected, focus)
            border = JBUI.Borders.empty(0, 8)
            toolTipText = com.intellij.openapi.util.text.HtmlChunk.text(value.toString()).toString()
            return this
        }
    }
}

internal fun rows(items: List<String>) = rows(DefaultListModel<String>().apply { addAll(items) }).apply {
    if (items.isNotEmpty()) selectedIndex = 0
}

internal fun JList<*>.open(action: () -> Unit) {
    addMouseListener(object : MouseAdapter() {
        override fun mouseClicked(e: MouseEvent) {
            if (e.clickCount == 2 && SwingUtilities.isLeftMouseButton(e)) uiRead(action)
        }
    })
    inputMap.put(KeyStroke.getKeyStroke("ENTER"), "open")
    actionMap.put("open", object : AbstractAction() {
        override fun actionPerformed(e: ActionEvent) = uiRead(action)
    })
}

internal fun scroller(component: JComponent) = JBScrollPane(component).apply {
    preferredSize = JBUI.size(240, 90)
}
