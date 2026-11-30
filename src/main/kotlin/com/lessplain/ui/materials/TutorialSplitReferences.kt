package com.lessplain.ui.materials

import com.lessplain.storage.GraphReferenceTarget
import com.lessplain.storage.MaterialReference
import com.lessplain.storage.TutorialReferenceKind
import com.lessplain.storage.TutorialReferenceTarget

/** 分屏只定位当前节点的一处讲解入口，旧逐步引用仍可通过引用菜单打开。 */
internal fun primaryTutorialReference(
    links: List<MaterialReference>, scope: GraphReferenceTarget,
    exists: (TutorialReferenceTarget) -> Boolean,
): TutorialReferenceTarget? = links.asSequence()
    .filter { it.graph == scope }
    .map { it.tutorial }
    .filter(exists)
    .minByOrNull { target ->
        when (target.kind) {
            TutorialReferenceKind.FOLDER -> 0
            TutorialReferenceKind.FILE -> 1
            TutorialReferenceKind.STEP -> 2
        }
    }
