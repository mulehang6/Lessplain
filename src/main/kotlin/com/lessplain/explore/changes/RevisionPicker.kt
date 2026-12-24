package com.lessplain.explore.changes

import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.util.text.HtmlChunk
import com.intellij.ui.ComboboxSpeedSearch
import com.intellij.util.ui.JBUI
import com.lessplain.ide.uiRead
import com.lessplain.ui.components.UnderstandingUiStyle as Theme
import java.awt.BorderLayout
import java.awt.Component
import java.awt.Dimension
import javax.swing.DefaultComboBoxModel
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.ListCellRenderer

internal data class RevisionChoice(val ref: String, val description: String) {
    val display = when {
        ref.startsWith("refs/") -> ref.substringAfter('/').substringAfter('/')
        ref.length >= 40 && ref.all { it in "0123456789abcdef" } -> ref.take(10)
        else -> ref
    }

    override fun toString() = if (ref.isEmpty()) description else "$display    ·    $description"
}

/** 两个端点共享一次读取的引用列表。显示短名，比较时始终使用完整 Git 引用。 */
internal class RevisionPicker(
    private val label: String, initial: String, choices: List<RevisionChoice>,
    private val prompt: (String) -> String?,
) {
    var ref = initial
        private set
    private val manual = RevisionChoice("", "输入修订号…")
    private val options = DefaultComboBoxModel((choices + manual).toTypedArray())
    val component = ComboBox(options)
    private var updating = false

    init {
        component.renderer = RevisionRenderer()
        component.maximumRowCount = 12
        component.setMinimumAndPreferredWidth(JBUI.scale(140))
        ComboboxSpeedSearch.installSpeedSearch(component) { it.toString() }
        select(initial)
        component.addActionListener {
            if (updating) return@addActionListener
            val choice = component.selectedItem as? RevisionChoice ?: return@addActionListener
            if (choice === manual) {
                select(ref)
                uiRead { prompt(ref) }?.trim()?.takeIf(String::isNotEmpty)?.let(::select)
            } else select(choice.ref)
        }
    }

    private fun select(value: String) {
        updating = true
        try {
            val selected = (0 until options.size).firstOrNull { options.getElementAt(it).ref == value }
                ?.let(options::getElementAt)
                ?: RevisionChoice(value, "指定版本").also { options.insertElementAt(it, options.size - 1) }
            ref = value
            options.selectedItem = selected
            component.toolTipText = HtmlChunk.text("$label · $ref").toString()
            component.accessibleContext.accessibleName = "$label $ref"
        } finally { updating = false }
    }
}

/** 关闭时只显示版本。弹出时把分支类型或提交说明放在独立的次要文字列。 */
internal class RevisionRenderer : JPanel(BorderLayout(JBUI.scale(16), 0)), ListCellRenderer<RevisionChoice> {
    private val name = JLabel().apply { putClientProperty("html.disable", true) }
    private val detail = JLabel().apply { putClientProperty("html.disable", true) }

    init {
        add(name, BorderLayout.CENTER)
        add(detail, BorderLayout.EAST)
    }

    override fun getListCellRendererComponent(
        list: JList<out RevisionChoice>, value: RevisionChoice?, index: Int, selected: Boolean, focus: Boolean,
    ): Component {
        val popup = index >= 0
        isOpaque = popup
        background = if (selected) list.selectionBackground else list.background
        name.font = list.font
        detail.font = list.font.deriveFont(list.font.size2D * 0.92f)
        name.foreground = if (selected) list.selectionForeground else list.foreground
        detail.foreground = if (selected) list.selectionForeground else Theme.muted
        name.text = value?.let { it.display.ifBlank { it.description } }.orEmpty()
        detail.isVisible = popup && !value?.ref.isNullOrEmpty()
        detail.text = value?.description
        detail.preferredSize = null
        val size = detail.preferredSize
        detail.preferredSize = Dimension(minOf(size.width, JBUI.scale(200)), size.height)
        border = if (popup) JBUI.Borders.empty(5, 10) else JBUI.Borders.empty()
        toolTipText = value?.let { HtmlChunk.text(it.toString()).toString() }
        getAccessibleContext().accessibleName = value?.toString()
        return this
    }

    override fun getPreferredSize(): Dimension = super.getPreferredSize().apply {
        width = width.coerceAtMost(JBUI.scale(580))
    }
}
