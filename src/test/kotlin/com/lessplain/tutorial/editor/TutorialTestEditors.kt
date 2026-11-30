package com.lessplain.tutorial.editor

import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.FileEditorProvider
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.lessplain.tutorial.TutorialEditorProvider
import com.lessplain.tutorial.TutorialFileEditor
import com.lessplain.tutorial.TutorialService

/** 轻量平台只读取文件上的 provider；显式接入真实教程编辑器，并复用已打开的 Tab。 */
internal fun prepareTutorialEditor(service: TutorialService, id: String) {
    val provider = TutorialEditorProvider()
    service.editorFile(id).putUserData(FileEditorProvider.KEY, object : FileEditorProvider by provider {
        override fun createEditor(project: Project, file: VirtualFile) =
            FileEditorManager.getInstance(project).getAllEditors(file).filterIsInstance<TutorialFileEditor>().firstOrNull { it.isValid }
                ?: provider.createEditor(project, file)
    })
}
