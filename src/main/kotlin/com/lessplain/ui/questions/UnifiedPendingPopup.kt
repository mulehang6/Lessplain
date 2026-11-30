package com.lessplain.ui.questions

import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.JBUI
import com.lessplain.ide.results.UnifiedPendingHandoff
import com.lessplain.model.UnifiedPendingItem
import java.awt.BorderLayout
import javax.swing.DefaultListModel
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JPanel

internal fun showUnifiedPending(anchor: JComponent, handoff: UnifiedPendingHandoff) {
    val model = DefaultListModel<UnifiedPendingItem>()
    val rows = JBList(model)
    rows.emptyText.text = "暂无待发问题"
    val renderer = javax.swing.DefaultListCellRenderer()
    rows.cellRenderer = javax.swing.ListCellRenderer { list, item, index, selected, focused ->
        renderer.getListCellRendererComponent(list, "${item.title} · ${item.questionText.lineSequence().first().take(80)}", index, selected, focused)
    }
    val copy = JButton("复制选中").apply { addActionListener { handoff.copy(rows.selectedValuesList) } }
    val remove = JButton("移除选中").apply { addActionListener { rows.selectedValuesList.forEach(handoff::remove) } }
    val all = JButton("复制全部待发").apply { addActionListener { handoff.copy(handoff.items) } }
    fun actions() {
        copy.isEnabled = !rows.isSelectionEmpty
        remove.isEnabled = copy.isEnabled && handoff.canRemove
        all.isEnabled = !model.isEmpty
    }
    rows.addListSelectionListener { actions() }
    val panel = JPanel(BorderLayout()).apply {
        preferredSize = JBUI.size(440, 260)
        add(JBScrollPane(rows), BorderLayout.CENTER)
        add(JPanel().apply { add(copy); add(remove); add(all) }, BorderLayout.SOUTH)
    }
    val popup = JBPopupFactory.getInstance().createComponentPopupBuilder(panel, rows)
        .setTitle("待发清单").setRequestFocus(true).setResizable(true).createPopup()
    val subscription = handoff.subscribe {
        val selected = rows.selectedValue?.id
        model.clear()
        model.addAll(handoff.items)
        rows.setSelectedValue(handoff.items.firstOrNull { it.id == selected } ?: handoff.items.firstOrNull(), true)
        rows.emptyText.text = handoff.error ?: "暂无待发问题"
        actions()
    }
    popup.addListener(object : com.intellij.openapi.ui.popup.JBPopupListener {
        override fun onClosed(event: com.intellij.openapi.ui.popup.LightweightWindowEvent) = subscription.close()
    })
    popup.showUnderneathOf(anchor)
}
