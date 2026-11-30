package com.lessplain.tutorial.reading

import com.intellij.openapi.editor.Document
import com.lessplain.ide.uiRead
import com.lessplain.tutorial.TutorialAnnotation
import com.lessplain.tutorial.TutorialService
import com.lessplain.tutorial.annotation.TutorialAnnotationWindows

/** 源码气泡和步骤导航共用的宿主。目录阅读只借用源码编辑器的显示设置。 */
internal interface TutorialStepHost {
    val id: String
    val service: TutorialService
    val document: Document
    val steps: TutorialStepReader
    val stepMode: Boolean
    val catalogEntryId: String? get() = null
    var onStepSelected: ((String) -> Unit)?
    fun refreshSteps()
    fun openStepQuestion(draft: TutorialAnnotation)
}

internal class TutorialReadingSession(
    override val service: TutorialService,
    override val id: String,
    override var onStepSelected: ((String) -> Unit)?,
    private val noticeChanged: () -> Unit,
    owner: java.awt.Component,
) : TutorialStepHost, AutoCloseable {
    override var catalogEntryId: String? = null
    private val reading = service.store.reading(id, true)
    override val document = service.document(id)
    override val stepMode = true
    override val steps = TutorialStepReader(this, reading, noticeChanged)
    private val subscription = service.onChanged { changed ->
        if (changed == id && !service.store.isUnavailable(id)) uiRead { refreshSteps() }
    }
    private val questions = TutorialAnnotationWindows(service.project, id, service, owner)

    init { steps.active(true) }

    override fun refreshSteps() = steps.prepare()
    override fun openStepQuestion(draft: TutorialAnnotation) = questions.open(draft)

    override fun close() {
        subscription.close()
        if (!service.store.readOnly && !service.store.isUnavailable(id)) {
            val previous = service.store.reading(id, true)
            service.store.saveReading(id, previous.copy(stepId = steps.stepId, followSource = steps.followSource), panel = true)
        }
        steps.close()
        questions.close()
    }
}
