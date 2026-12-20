package com.ghadd.feature.shield.pause

import com.ghadd.core.detection.PixelFrame
import com.ghadd.core.model.BoundingBox
import kotlin.math.ceil
import kotlin.math.floor

/**
 * Android 11 to 13: a display screenshot also shows Ghadd's own floating views (decision 0058).
 * This paints them out of the frame before any check reads it. So no model sees the pause button,
 * and its look never changes a frame. Android 14 and later capture the app's window alone.
 */
internal object FrameMask {
    /** Fills each of [boxes] (screen pixels) with the mean colour of the pixels around it. */
    fun paintOut(
        frame: PixelFrame,
        boxes: List<BoundingBox>,
    ) {
        for (box in boxes) paintOut(frame, box)
    }

    private fun paintOut(
        frame: PixelFrame,
        box: BoundingBox,
    ) {
        // One frame pixel more on each side: the frame is scaled, so an edge can bleed into its neighbour.
        val left = (floor(frame.toFrameX(box.left)).toInt() - 1).coerceAtLeast(0)
        val top = (floor(frame.toFrameY(box.top)).toInt() - 1).coerceAtLeast(0)
        val right = (ceil(frame.toFrameX(box.right)).toInt() + 1).coerceAtMost(frame.width)
        val bottom = (ceil(frame.toFrameY(box.bottom)).toInt() + 1).coerceAtMost(frame.height)
        if (left >= right || top >= bottom) return
        val fill = ringMean(frame, left, top, right, bottom)
        val pixels = frame.pixels
        for (y in top until bottom) {
            val row = y * frame.width
            pixels.fill(fill, row + left, row + right)
        }
    }

    /** The mean colour of the one-pixel ring around the box. Mid grey when the box fills the frame. */
    private fun ringMean(
        frame: PixelFrame,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
    ): Int {
        var r = 0L
        var g = 0L
        var b = 0L
        var n = 0

        fun add(
            x: Int,
            y: Int,
        ) {
            if (x < 0 || y < 0 || x >= frame.width || y >= frame.height) return
            val p = frame.pixels[y * frame.width + x]
            r += p shr 16 and 0xFF
            g += p shr 8 and 0xFF
            b += p and 0xFF
            n++
        }
        for (x in left - 1..right) {
            add(x, top - 1)
            add(x, bottom)
        }
        for (y in top until bottom) {
            add(left - 1, y)
            add(right, y)
        }
        if (n == 0) return MID_GREY
        return (0xFF shl 24) or ((r / n).toInt() shl 16) or ((g / n).toInt() shl 8) or (b / n).toInt()
    }

    private const val MID_GREY = 0xFF808080.toInt()
}
