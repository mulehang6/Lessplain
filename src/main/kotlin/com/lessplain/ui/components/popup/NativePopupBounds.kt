package com.lessplain.ui.components.popup

import com.intellij.openapi.ui.popup.JBPopup
import java.awt.Dimension
import java.awt.GraphicsConfiguration
import java.awt.GraphicsEnvironment
import java.awt.Point
import java.awt.Rectangle
import java.awt.Toolkit

/** 内容重新排版后沿原窗口位置约束到当前屏幕。 */
internal fun JBPopup?.repackWithinScreen() {
    val popup = this?.takeIf { !it.isDisposed && it.isVisible } ?: return
    val location = nativePopupLocation(popup)
    popup.content.preferredSize = null
    popup.pack(true, true)
    setNativePopupBounds(popup, clampPopupBounds(location, popup.size, usableScreenBoundsAt(location)))
}

/** JBPopup 返回内容原点，限制位置时需使用整个原生窗口的原点。 */
internal fun nativePopupLocation(popup: JBPopup): Point {
    val location = popup.locationOnScreen
    val insets = popup.content.insets
    return Point(location.x - insets.left, location.y - insets.top)
}

/** 公开尺寸和位置设置使用内容坐标，调用方负责约束原生窗口。 */
internal fun setNativePopupBounds(popup: JBPopup, bounds: Rectangle) {
    val insets = popup.content.insets
    popup.size = Dimension(
        (bounds.width - insets.left - insets.right).coerceAtLeast(1),
        (bounds.height - insets.top - insets.bottom).coerceAtLeast(1),
    )
    popup.setLocation(Point(bounds.x + insets.left, bounds.y + insets.top))
}

/** 调整大小时保留当前左上位置，也适用于位于主屏左侧的显示器。 */
internal fun clampPopupBounds(location: Point, size: Dimension, screen: Rectangle): Rectangle {
    val width = size.width.coerceAtLeast(1).coerceAtMost(screen.width.coerceAtLeast(1))
    val height = size.height.coerceAtLeast(1).coerceAtMost(screen.height.coerceAtLeast(1))
    val maxX = screen.x + screen.width - width
    val maxY = screen.y + screen.height - height
    val x = location.x.coerceIn(screen.x, maxX.coerceAtLeast(screen.x))
    val y = location.y.coerceIn(screen.y, maxY.coerceAtLeast(screen.y))
    return Rectangle(x, y, width, height)
}

/** 原生弹层共用公开 AWT 显示器边界，并排除任务栏。 */
internal fun usableScreenBoundsAt(point: Point): Rectangle {
    val environment = GraphicsEnvironment.getLocalGraphicsEnvironment()
    val configuration = environment.screenDevices
        .asSequence()
        .flatMap { it.configurations.asSequence() }
        .firstOrNull { it.bounds.contains(point) }
        ?: environment.defaultScreenDevice.defaultConfiguration
    return configuration.usableBounds()
}

private fun GraphicsConfiguration.usableBounds(): Rectangle {
    val bounds = Rectangle(bounds)
    val insets = Toolkit.getDefaultToolkit().getScreenInsets(this)
    bounds.x += insets.left
    bounds.y += insets.top
    bounds.width = (bounds.width - insets.left - insets.right).coerceAtLeast(1)
    bounds.height = (bounds.height - insets.top - insets.bottom).coerceAtLeast(1)
    return bounds
}
