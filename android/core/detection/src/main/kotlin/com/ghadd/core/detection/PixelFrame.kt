package com.ghadd.core.detection

import com.ghadd.core.model.BoundingBox

/**
 * A reusable ARGB_8888 image of the screen, or of one window, row by row with stride [width].
 *
 * The frame can be smaller than the screen. Frame pixel (x, y) shows screen point
 * ([screenLeft] + x * [screenScale], [screenTop] + y * [screenScale]).
 * [includesOverlay] is true when the capture also shows the shield's own overlay (Android 11 to 13).
 *
 * Not thread-safe. The capture fills it; detectors and classifiers only read it.
 */
class PixelFrame(
    capacity: Int = 0,
) {
    var pixels: IntArray = IntArray(capacity)
        private set
    var width: Int = 0
        private set
    var height: Int = 0
        private set
    var screenLeft: Float = 0f
        private set
    var screenTop: Float = 0f
        private set
    var screenScale: Float = 1f
        private set
    var includesOverlay: Boolean = false
        private set

    /** Prepares the frame for new pixels. Grows [pixels] only when it is too small. */
    fun reset(
        width: Int,
        height: Int,
        screenLeft: Float = 0f,
        screenTop: Float = 0f,
        screenScale: Float = 1f,
        includesOverlay: Boolean = false,
    ) {
        require(width > 0 && height > 0) { "frame size must be positive: ${width}x$height" }
        require(screenScale > 0f) { "screenScale must be positive" }
        if (pixels.size < width * height) pixels = IntArray(width * height)
        this.width = width
        this.height = height
        this.screenLeft = screenLeft
        this.screenTop = screenTop
        this.screenScale = screenScale
        this.includesOverlay = includesOverlay
    }

    fun toScreenX(frameX: Float): Float = screenLeft + frameX * screenScale

    fun toScreenY(frameY: Float): Float = screenTop + frameY * screenScale

    fun toFrameX(screenX: Float): Float = (screenX - screenLeft) / screenScale

    fun toFrameY(screenY: Float): Float = (screenY - screenTop) / screenScale

    /** The part of the screen this frame shows. */
    val screenBounds: BoundingBox
        get() = BoundingBox(screenLeft, screenTop, toScreenX(width.toFloat()), toScreenY(height.toFloat()))

    /** Gray level 0 to 255 of one pixel. */
    fun gray(
        x: Int,
        y: Int,
    ): Int {
        val p = pixels[y * width + x]
        return ((p shr 16 and 0xFF) * 77 + (p shr 8 and 0xFF) * 150 + (p and 0xFF) * 29) shr 8
    }
}
