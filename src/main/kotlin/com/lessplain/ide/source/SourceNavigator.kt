package com.lessplain.ide.source

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.editor.Document
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiDocumentManager
import com.lessplain.ide.source.anchor.commitSourceDocuments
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

/** 重复文本匹配不能作为锚点已移动的证明。 */
internal fun locateSource(project: Project, anchor: SourceAnchor): LocatedSource {
    return commitSourceDocuments(project) { resolveSourceInReadAction(project, anchor).located }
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

internal fun navigateToSource(
    project: Project,
    anchor: SourceAnchor,
    animation: SourceScrollAnimation,
    located: LocatedSource = locateSource(project, anchor),
    resolvedFile: VirtualFile? = null,
    requestFocus: Boolean = true,
): LocatedSource {
    val offset = located.offset ?: return located
    val root = Path.of(project.basePath ?: return located).toAbsolutePath().normalize()
    val file = resolvedFile ?: ApplicationManager.getApplication().runReadAction<VirtualFile?> {
        LocalFileSystem.getInstance().findFileByNioFile(root.resolve(anchor.path).normalize())
    } ?: return located
    val editor = FileEditorManager.getInstance(project).selectedTextEditor
    if (editor != null && !editor.isDisposed && FileDocumentManager.getInstance().getFile(editor.document) == file) {
        animation.moveTo(editor, offset)
        editor.selectionModel.removeSelection()
        return located
    }
    animation.cancel()
    OpenFileDescriptor(project, file, offset).navigate(requestFocus)
    FileEditorManager.getInstance(project).selectedTextEditor?.takeIf {
        FileDocumentManager.getInstance().getFile(it.document) == file
    }?.selectionModel?.removeSelection()
    return located
}
