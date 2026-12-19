package com.lessplain.tutorial.reading

import com.lessplain.tutorial.markdown.TutorialStep
import com.lessplain.tutorial.markdown.tutorialReadingSteps
import com.lessplain.tutorial.markdown.tutorialSteps
import com.lessplain.ide.source.copyStaleSource
import com.lessplain.tutorial.TutorialAnnotation
import com.lessplain.tutorial.TutorialProblem
import com.lessplain.tutorial.TutorialReadingState
import com.lessplain.tutorial.catalog.CatalogItem

/** 目录选择与气泡导航共用的讲解状态，不再持有逐点展示页面、工具栏或滚轮策略。 */
internal class TutorialStepReader(private val view: TutorialStepHost, reading: TutorialReadingState, private val noticeChanged: () -> Unit = {}) : AutoCloseable {
    private val service = view.service
    private val follower = TutorialSourceFollower(service.sources) {
        staleSourceId = followedSourceId
        notice = "源码已变化，请重新绑定当前讲解点"
        bubble?.showStaleSource()
    }
    private var bubble: TutorialSourceBubble? = null
    private var presentedId: String? = null
    private var currentId = reading.stepId
    private var points = emptyList<TutorialStep>()
    private var baseSteps = emptyList<TutorialStep>()
    private var stepIndices = emptyMap<String, Int>()
    private var preparedStamp: Long? = null
    private var preparedAnnotations = emptyList<TutorialAnnotation>()
    private var active = false
    private var pendingEntry = false
    private var closed = false
    private var currentSource: String? = null
    private var followedSourceId: String? = null
    var staleSourceId: String? = null
        private set

    fun copyStaleSource() {
        val point = current ?: return
        val source = staleSourceId ?: return
        service.attempt { service.copyStaleSource(view.id, point.id, source) }
    }
    var notice = ""
        private set(value) {
            field = value
            noticeChanged()
        }
    var followSource = reading.followSource
        private set
    private val currentIndex get() = stepIndices[currentId] ?: if (points.isEmpty()) -1 else 0
    val current get() = points.getOrNull(currentIndex)
    val stepId get() = current?.id
    fun find(id: String) = stepIndices[id]?.let(points::get)
    val answer get() = current?.answerId?.let(service.store::annotation)
    /** 图内阅读只沿此节点实际关联的步骤移动，目录阅读保留原来的跨文件逻辑。 */
    var linkedNavigation: LinkedStepNavigation? = null
    fun canMove(delta: Int) = linkedNavigation?.available(delta) ?: (currentIndex + delta in points.indices)
    fun adjacentFile(delta: Int): CatalogItem? = if (current == null || linkedNavigation != null) null
        else service.catalog.adjacentFile(service.store.list(), view.id, view.catalogEntryId, delta)

    init { prepare() }

    fun prepare() {
        if (closed) return
        val stamp = view.document.modificationStamp
        val annotations = service.store.annotations(view.id)
        if (stamp != preparedStamp || annotations != preparedAnnotations) {
            val oldIndex = currentIndex.coerceAtLeast(0)
            if (stamp != preparedStamp) baseSteps = tutorialSteps(view.document.text)
            points = tutorialReadingSteps(baseSteps, annotations)
            stepIndices = buildMap { points.forEachIndexed { index, step -> putIfAbsent(step.id, index) } }
            preparedStamp = stamp
            preparedAnnotations = annotations
            if (currentId !in stepIndices) currentId = points.getOrNull(oldIndex.coerceAtMost(points.lastIndex))?.id
        }
        val point = current
        if (currentSource != point?.sourceId || presentedId != null && presentedId != point?.id) stopFollowing()
        currentSource = point?.sourceId
        if (!view.stepMode) stopFollowing() else point?.let { bubble?.refresh(it) }
    }

    fun move(delta: Int) {
        if (closed || !view.stepMode) return
        linkedNavigation?.let { it.move(delta); return }
        val point = points.getOrNull(currentIndex + delta)
        if (point != null) select(point.id)
        else adjacentFile(delta)?.let { item -> service.attempt { service.navigation.continueIn(item, delta) } }
    }

    fun select(id: String) {
        val point = find(id) ?: run {
            service.store.annotations(view.id).firstOrNull { "answer:${it.id}" == id }?.let(view::openStepQuestion)
            return
        }
        currentId = point.id
        view.refreshSteps()
        if (followSource) follow(force = true)
        view.onStepSelected?.invoke(point.id)
        service.navigation.markViewed(view.id, point.answerId, point.id)
    }

    fun active(value: Boolean) { active = value; if (value && pendingEntry) { pendingEntry = false; follow() } }
    fun enter() {
        if (closed || !view.stepMode) return
        pendingEntry = !active
        if (active) follow()
    }
    fun setFollowing(value: Boolean) { followSource = value; if (value) follow(force = true) else stopFollowing() }
    fun locate() = follow(force = true)

    /** 只有显式选点或定位才联动；普通 Tab 激活不会重复拉回源码。 */
    private fun follow(force: Boolean = false) {
        if ((!active && !force) || !view.stepMode || !force && !followSource) return
        staleSourceId = null
        notice = ""
        try {
            val point = current ?: return
            service.activeStepReader?.takeUnless { it === this }?.stopFollowing()
            stopFollowing()
            val index = currentIndex
            val previous = if (point.sourceId != null) null else
                (index - 1 downTo 0).firstNotNullOfOrNull { points[it].sourceId }
            followedSourceId = point.sourceId ?: previous ?:
                (index + 1 until points.size).firstNotNullOfOrNull { points[it].sourceId }
            val target = follower.show(followedSourceId, highlightCode = point.sourceId != null)
                ?: com.intellij.openapi.fileEditor.FileEditorManager.getInstance(service.project).selectedTextEditor
                    ?.let { it to (it.caretModel.offset..it.caretModel.offset) }
                ?: run { notice = "请先打开一个源码文件，再定位当前讲解"; return }
            val editor = target.first as? com.intellij.openapi.editor.ex.EditorEx
                ?: throw TutorialProblem("BUBBLE_UNAVAILABLE", "source", "当前编辑器无法展示内嵌讲解")
            bubble = TutorialSourceBubble(view, editor, point, target.second, ::question, above = point.sourceId == null && previous == null)
            presentedId = point.id
            service.activeStepReader = this
        } catch (failure: TutorialProblem) {
            stopFollowing()
            staleSourceId = followedSourceId
            notice = "源码未联动：${failure.message}"
        }
    }

    fun stopFollowing() {
        pendingEntry = false
        bubble?.close(); bubble = null; presentedId = null
        follower.clear()
        if (service.activeStepReader === this) service.activeStepReader = null
    }
    fun question(selected: String?, range: IntRange?): TutorialAnnotation {
        val point = current ?: throw TutorialProblem("NOT_FOUND", "step", "当前讲解点不存在")
        val parent = answer
        val sourceRange = range ?: point.range
        val draft = service.annotationDraft(view.id, sourceRange.first, sourceRange.last + 1, "question", parent?.id)
        return draft.copy(quote = selected?.takeIf { it.isNotBlank() } ?: parent?.answer ?: draft.quote,
            stepId = parent?.stepId ?: point.id, stepSourceId = point.sourceId)
    }
    override fun close() { closed = true; stopFollowing(); follower.close() }
}


internal interface LinkedStepNavigation {
    fun available(delta: Int): Boolean
    fun move(delta: Int)
}
