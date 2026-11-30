package com.lessplain.tutorial.editor

import com.intellij.openapi.ui.popup.JBPopup
import com.intellij.openapi.ui.popup.JBPopupListener
import com.intellij.openapi.ui.popup.LightweightWindowEvent
import com.intellij.openapi.util.Disposer
import com.lessplain.tutorial.TutorialDiagram
import com.lessplain.tutorial.TutorialResourceState
import com.lessplain.tutorial.TutorialSimulation

/** 项目拥有已打开的资源窗口，当前步骤只负责提供入口。 */
internal class TutorialResourcePopups : AutoCloseable {
    private data class Key(val tutorialId: String, val resourceId: String)
    private val diagrams = mutableMapOf<Key, TutorialPopupSlot<TutorialDiagram>>()
    private val simulations = mutableMapOf<Key, TutorialPopupSlot<TutorialSimulation>>()

    fun diagram(tutorialId: String, resourceId: String) = slot(diagrams, Key(tutorialId, resourceId))
    fun simulation(tutorialId: String, resourceId: String) = slot(simulations, Key(tutorialId, resourceId))

    private fun <T> slot(slots: MutableMap<Key, TutorialPopupSlot<T>>, key: Key): TutorialPopupSlot<T> =
        slots.getOrPut(key) { TutorialPopupSlot { slots.remove(key) } }

    /** 源码入口已经移除时也能刷新，资源不存在才关闭。 */
    fun refresh(id: String, resources: TutorialResourceState?) {
        fun <T> refreshSlots(slots: Map<Key, TutorialPopupSlot<T>>, resourcesById: Map<String, T>) {
            slots.filterKeys { it.tutorialId == id }.forEach { (key, slot) ->
                resourcesById[key.resourceId]?.let(slot::refresh) ?: slot.close()
            }
        }
        refreshSlots(diagrams, resources?.diagrams.orEmpty().associateBy { it.id })
        refreshSlots(simulations, resources?.simulations.orEmpty().associateBy { it.id })
    }

    override fun close() {
        (diagrams.values.toList() + simulations.values.toList()).forEach { it.close() }
        diagrams.clear()
        simulations.clear()
    }
}

/** 一个窗口和若干临时卡片共享同一个状态；独立卡片可随自身释放。 */
internal class TutorialPopupSlot<T>(private val idle: (() -> Unit)? = null) : AutoCloseable {
    private class Open<T>(val popup: JBPopup, var resource: T, val refresh: (T) -> Unit, val release: () -> Unit)
    private var entry: Open<T>? = null
    private val listeners = mutableSetOf<() -> Unit>()
    val isOpen get() = entry != null

    fun attach(changed: () -> Unit): AutoCloseable {
        listeners += changed
        return AutoCloseable {
            listeners -= changed
            if (idle == null) close()
            notifyListeners()
        }
    }

    fun open(popup: JBPopup, resource: T, refresh: (T) -> Unit, release: () -> Unit) {
        check(entry == null)
        val next = Open(popup, resource, refresh, release)
        entry = next
        popup.addListener(object : JBPopupListener {
            override fun onClosed(event: LightweightWindowEvent) = release(next)
        })
        Disposer.register(popup) { release(next) }
        notifyListeners()
    }

    fun refresh(resource: T) {
        val open = entry ?: return
        if (open.resource == resource) return
        open.refresh(resource)
        open.resource = resource
    }

    fun caption(title: String) { entry?.popup?.setCaption(title) }

    private fun release(open: Open<T>) {
        if (entry !== open) return
        entry = null
        try { open.release() } finally { notifyListeners() }
    }

    private fun notifyListeners() {
        listeners.toList().forEach { it() }
        if (!isOpen && listeners.isEmpty()) idle?.invoke()
    }

    override fun close() {
        val open = entry ?: return
        try {
            open.popup.cancel()
            if (!open.popup.isDisposed) Disposer.dispose(open.popup)
        } finally {
            release(open)
        }
    }
}
