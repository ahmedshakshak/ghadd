package com.ghadd.feature.shield

import com.ghadd.core.model.BoundingBox

/**
 * Where a screenshot sits on the screen (decision 0039). Pure functions, screen pixels.
 *
 * `takeScreenshotOfWindow` returns the window's whole surface. Android reports the window's
 * visible bounds, which can be smaller (system windows that take touches cut them) or stale (an
 * opening animation). `takeScreenshot` returns the whole display.
 */
object CaptureGeometry {
    /**
     * Top-left screen point of a window screenshot of [bufferWidth] x [bufferHeight] pixels.
     * The window must contain its visible [bounds] and should lie on the [screen]. When several
     * places fit, the one closest to the bounds' top-left corner wins. When none fits (bounds from
     * an animation, partly off the screen), the bounds' corner is moved onto the screen.
     */
    fun windowOrigin(
        bufferWidth: Int,
        bufferHeight: Int,
        bounds: BoundingBox,
        screen: BoundingBox,
    ): Pair<Float, Float> =
        axis(bounds.left, bounds.right, bufferWidth.toFloat(), screen.left, screen.right) to
            axis(bounds.top, bounds.bottom, bufferHeight.toFloat(), screen.top, screen.bottom)

    private fun axis(
        start: Float,
        end: Float,
        size: Float,
        screenStart: Float,
        screenEnd: Float,
    ): Float {
        // The window [o, o + size] contains [start, end]: o in [end - size, start].
        // It lies on the screen: o in [screenStart, screenEnd - size].
        val low = maxOf(end - size, screenStart)
        val high = minOf(start, screenEnd - size)
        if (low <= high) return high
        return start.coerceIn(screenStart, maxOf(screenStart, screenEnd - size))
    }
}
