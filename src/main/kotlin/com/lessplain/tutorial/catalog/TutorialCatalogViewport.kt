package com.lessplain.tutorial.catalog

import java.awt.Point
import javax.swing.JTree
import javax.swing.JViewport
import javax.swing.tree.TreePath

/** 记录顶部可见行及其像素偏移，行的身份由目录提供。 */
internal fun captureCatalogViewport(
    tree: JTree,
    viewport: JViewport,
    key: (TreePath) -> String?,
): Pair<String, Int>? {
    val y = viewport.viewPosition.y
    val path = tree.getClosestPathForLocation(0, y) ?: return null
    val id = key(path) ?: return null
    val bounds = tree.getPathBounds(path) ?: return null
    return id to y - bounds.y
}

internal fun applyCatalogViewport(tree: JTree, viewport: JViewport, path: TreePath?, offset: Int) {
    val target = path?.let(tree::getPathBounds)?.let { it.y + offset } ?: 0
    val maximum = (tree.preferredSize.height - viewport.extentSize.height).coerceAtLeast(0)
    viewport.viewPosition = Point(0, target.coerceIn(0, maximum))
}
