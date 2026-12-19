package com.lessplain.explore

import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.lessplain.ide.uiRead
import java.nio.file.Path
import javax.swing.JButton
import javax.swing.DefaultListCellRenderer

internal data class RevisionChoice(val ref: String, val description: String) {
    val display = when {
        ref.startsWith("refs/") -> ref.substringAfter('/').substringAfter('/')
        ref.length >= 40 && ref.all { it in "0123456789abcdef" } -> ref.take(10)
        else -> ref
    }

    override fun toString() = if (ref.isEmpty()) description else "$display    ·    $description"
}

/** 使用平台可搜索列表，选择仅更新本次比较的端点。 */
internal class RevisionPicker(private val dock: ReadingDock, private val label: String, initial: String) {
    var ref = initial
        private set
    val component: JButton = button("") { open() }

    init {
        component.putClientProperty("html.disable", true)
        select(initial)
    }

    private fun select(value: String) {
        ref = value
        component.text = RevisionChoice(ref, "").display + "  ▾"
        component.toolTipText = "$label · $ref"
        component.accessibleContext.accessibleName = "$label $ref"
    }

    private fun open() {
        val path = dock.project.basePath ?: return
        dock.load({ RevisionDiff(Path.of(path)).choices() }) { choices ->
            if (!component.isShowing) return@load
            val manual = RevisionChoice("", "输入修订号…")
            JBPopupFactory.getInstance().createPopupChooserBuilder(listOf(manual) + choices)
                .setTitle("选择$label")
                .setRenderer(DefaultListCellRenderer().apply { putClientProperty("html.disable", true) })
                .setNamerForFiltering { it.toString() }
                .setItemChosenCallback { choice ->
                    uiRead {
                        val value = if (choice === manual)
                            Messages.showInputDialog(dock.project, "提交、分支或标签", "输入$label", null, ref, null)
                        else choice.ref
                        value?.trim()?.takeIf(String::isNotEmpty)?.let(::select)
                    }
                }.createPopup().showUnderneathOf(component)
        }
    }
}
