package com.lessplain.ide.source

import com.intellij.openapi.editor.Document
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiDocumentManager
import com.lessplain.ide.source.anchor.functionOffsetsForSymbol
import com.lessplain.ide.source.anchor.matchAnchorText
import com.lessplain.ide.source.anchor.symbolPathAt
import com.lessplain.model.SourceAnchor
import java.nio.file.Path

enum class LocationStatus { EXACT, RELOCATED, UNRESOLVED, AMBIGUOUS }
enum class EvidenceStatus { UNCHANGED, CHANGED, UNKNOWN }

data class LocatedSource(
    val location: LocationStatus,
    val evidence: EvidenceStatus,
    val offset: Int? = null,
)

/** 后台读取完成时冻结文档版本；界面应用前必须检查该版本仍然有效。 */
internal data class SourceResolution(
    val located: LocatedSource,
    val file: VirtualFile? = null,
    val document: Document? = null,
    val modificationStamp: Long? = null,
) {
    fun isCurrent(): Boolean = file?.isValid != false && document?.modificationStamp == modificationStamp
}

/** 调用者提供已提交文档的可取消读操作，不能在 EDT 中执行全文哈希和 PSI 遍历。 */
internal fun resolveSourceInReadAction(project: Project, anchor: SourceAnchor): SourceResolution {
    fun unresolved() = SourceResolution(LocatedSource(LocationStatus.UNRESOLVED, EvidenceStatus.UNKNOWN))
    ProgressManager.checkCanceled()
    val root = Path.of(project.basePath ?: return unresolved())
        .toAbsolutePath().normalize()
    val path = root.resolve(anchor.path).normalize()
    if (!path.startsWith(root)) return unresolved()
    val file = LocalFileSystem.getInstance().findFileByNioFile(path)
        ?: return unresolved()
    val document = FileDocumentManager.getInstance().getDocument(file)
        ?: return unresolved()
    val psi = PsiDocumentManager.getInstance(project).getPsiFile(document)
    val located = matchAnchorText(
        anchor, document.text, { offset -> symbolPathAt(psi?.findElementAt(offset)) },
        { symbol -> functionOffsetsForSymbol(psi, symbol) })
    return SourceResolution(located, file, document, document.modificationStamp)
}

/** 只使用后台已定位并通过版本检查的文件，不在界面线程重新查找源码。 */
internal fun navigateToSource(
    project: Project,
    resolution: SourceResolution,
    animation: SourceScrollAnimation,
    requestFocus: Boolean,
) {
    val file = resolution.file ?: return
    val offset = resolution.located.offset ?: return
    val editor = FileEditorManager.getInstance(project).selectedTextEditor
    if (editor != null && !editor.isDisposed && FileDocumentManager.getInstance().getFile(editor.document) == file) {
        animation.moveTo(editor, offset)
        editor.selectionModel.removeSelection()
        return
    }
    animation.cancel()
    OpenFileDescriptor(project, file, offset).navigate(requestFocus)
    FileEditorManager.getInstance(project).selectedTextEditor?.takeIf {
        FileDocumentManager.getInstance().getFile(it.document) == file
    }?.selectionModel?.removeSelection()
}
