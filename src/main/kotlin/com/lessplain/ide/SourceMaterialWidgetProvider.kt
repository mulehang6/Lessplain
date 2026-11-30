package com.lessplain.ide

import com.intellij.icons.AllIcons
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.EditorKind
import com.intellij.openapi.editor.markup.InspectionWidgetActionProvider
import com.intellij.openapi.project.DumbAwareAction
import com.lessplain.ide.source.SourceMaterialIndex
import com.lessplain.ide.source.nextMaterialHit
import com.lessplain.ui.showEditorMaterialCard
import com.lessplain.ui.showEditorMaterials

/** 编辑器的检查小部件会展开此三个动作。 */
class SourceMaterialWidgetProvider : InspectionWidgetActionProvider {
    override fun createAction(editor: Editor): DefaultActionGroup? {
        val project = editor.project ?: return null
        if (editor.editorKind != EditorKind.MAIN_EDITOR || project.basePath == null) return null
        val index = project.getService(SourceMaterialIndex::class.java)
        index.track(editor)
        val count = object : DumbAwareAction("关联材料") {
            init { templatePresentation.putClientProperty(com.intellij.openapi.actionSystem.ex.ActionUtil.SHOW_TEXT_IN_TOOLBAR, true) }

            override fun getActionUpdateThread() = ActionUpdateThread.EDT
            override fun update(event: AnActionEvent) {
                val size = index.hits(editor).size
                event.presentation.isEnabledAndVisible = size > 0
                event.presentation.text = size.toString()
                event.presentation.description = "$size 条 Lessplain 关联材料"
            }
            override fun actionPerformed(event: AnActionEvent) = showEditorMaterials(editor, index.hits(editor))
        }
        fun jump(forward: Boolean) = object : DumbAwareAction(
            if (forward) "下一处 Lessplain 材料" else "上一处 Lessplain 材料", null,
            if (forward) AllIcons.Actions.FindAndShowNextMatchesSmall else AllIcons.Actions.FindAndShowPrevMatchesSmall,
        ) {
            override fun getActionUpdateThread() = ActionUpdateThread.EDT
            override fun update(event: AnActionEvent) {
                event.presentation.isEnabledAndVisible = index.hits(editor).isNotEmpty()
            }
            override fun actionPerformed(event: AnActionEvent) {
                nextMaterialHit(index.hits(editor), editor.caretModel.offset, forward)?.let { showEditorMaterialCard(editor, it) }
            }
        }
        return DefaultActionGroup(count, jump(false), jump(true))
    }
}
