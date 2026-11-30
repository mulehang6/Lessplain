package com.lessplain.tutorial.catalog

import com.lessplain.tutorial.TutorialRecord
import com.lessplain.tutorial.TutorialService
import com.lessplain.ui.components.NativeMenuItem
import javax.swing.AbstractAction
import javax.swing.JComponent
import javax.swing.KeyStroke

internal fun tutorialFileMenu(service: TutorialService, item: CatalogItem, record: TutorialRecord, reference: NativeMenuItem?, open: () -> Unit) =
    listOfNotNull(
        NativeMenuItem("打开", perform = open),
        NativeMenuItem("在编辑器打开") { service.attempt { service.open(record.id) } },
        NativeMenuItem("剪切", !service.store.readOnly) { service.catalogClipboard.put(item, cut = true) },
        NativeMenuItem("复制") { service.catalogClipboard.put(item, cut = false) },
        reference,
        NativeMenuItem("删除", !service.store.readOnly) { service.deleteTutorial(record.id) },
    )

/** 目录树及搜索结果沿用文件操作的键盘习惯。 */
internal fun installCatalogClipboardKeys(
    component: JComponent, service: TutorialService, selected: () -> CatalogItem?, pasteTarget: () -> String?,
) {
    fun bind(key: String, perform: () -> Unit) {
        component.inputMap.put(KeyStroke.getKeyStroke("ctrl $key"), "catalog.$key")
        component.actionMap.put("catalog.$key", object : AbstractAction() {
            override fun actionPerformed(event: java.awt.event.ActionEvent) = perform()
        })
    }
    bind("X") { if (!service.store.readOnly) selected()?.let { service.catalogClipboard.put(it, cut = true) } }
    bind("C") { selected()?.let { service.catalogClipboard.put(it, cut = false) } }
    bind("V") { service.attempt { service.catalogClipboard.paste(pasteTarget()) } }
}
