package com.lessplain.core

import java.awt.datatransfer.StringSelection
import java.awt.datatransfer.Transferable

/** 读取和格式化先完成；写入失败时恢复原剪贴板，包括非文本内容。 */
internal fun replaceQuestionClipboard(
    text: String,
    read: () -> Transferable?,
    write: (Transferable) -> Unit,
) {
    val previous = read()
    try {
        write(StringSelection(text))
    } catch (failure: Exception) {
        if (previous != null) {
            try { write(previous) } catch (restoreFailure: Exception) { failure.addSuppressed(restoreFailure) }
        }
        throw failure
    }
}
