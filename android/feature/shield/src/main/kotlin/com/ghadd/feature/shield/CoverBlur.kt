package com.ghadd.feature.shield

import com.ghadd.core.detection.PixelFrame
import com.ghadd.core.model.BlurStrength
import com.ghadd.core.model.BoundingBox
import kotlin.math.roundToInt

/** A small picture, row by row. Drawn stretched with filtering, it reads as a heavy blur. */
class BlurPatch(
    val columns: Int,
    val rows: Int,
    /** ARGB, row by row. */
    val pixels: IntArray,
) {
    init {
        require(columns > 0 && rows > 0 && pixels.size == columns * rows) { "bad blur patch" }
    }
}

/** A blurred picture drawn over [rect], in screen pixels. It moves with its cover. */
data class PlacedBlur(
    val image: BlurPatch,
    val rect: BoundingBox,
) {
    fun shifted(
        dx: Float,
        dy: Float,
    ): PlacedBlur = if (dx == 0f && dy == 0f) this else copy(rect = OverlayLayout.shifted(rect, dx, dy))
}

/** How strong a blur is: one cell in screen pixels, and the smoothing passes (decision 0061). */
data class BlurSpec(
    val cellPx: Float,
    val passes: Int,
) {
    init {
        require(cellPx > 0f && passes >= 0) { "bad blur spec" }
    }

    companion object {
        /** The slider's [strength] on a screen with [density] pixels per dp. */
        fun of(
            strength: Int,
            density: Float,
        ): BlurSpec = BlurSpec(BlurStrength.cellDp(strength) * density.coerceAtLeast(MIN_DENSITY), BlurStrength.PASSES)

        private const val MIN_DENSITY = 0.5f
    }
}

/**
 * Decision 0061: the blur of blurred covers. It shrinks a region into a few averaged cells, smooths
 * them, and the overlay stretches them back with filtering. It never keeps the region's pixels. Pure.
 */
object CoverBlur {
    /** Cells per side at most. Bigger regions get bigger cells, so the cost stays bounded. */
    const val MAX_CELLS = 64

    /** Samples per cell side at most. Enough for a steady average. */
    const val SAMPLES = 8

    /** The blur of [screenBox] in [frame], placed where it was cut. Null outside the frame. */
    fun blur(
        frame: PixelFrame,
        screenBox: BoundingBox,
        spec: BlurSpec,
    ): PlacedBlur? {
        val left = frame.toFrameX(screenBox.left).coerceIn(0f, frame.width.toFloat())
        val top = frame.toFrameY(screenBox.top).coerceIn(0f, frame.height.toFloat())
        val right = frame.toFrameX(screenBox.right).coerceIn(0f, frame.width.toFloat())
        val bottom = frame.toFrameY(screenBox.bottom).coerceIn(0f, frame.height.toFloat())
        val image =
            shrink(frame.pixels, frame.width, frame.height, left, top, right, bottom, spec.cellPx / frame.screenScale, spec.passes)
                ?: return null
        return PlacedBlur(image, BoundingBox(frame.toScreenX(left), frame.toScreenY(top), frame.toScreenX(right), frame.toScreenY(bottom)))
    }

    /** The whole frame, blurred: what a cover shows the moment it appears. */
    fun screen(
        frame: PixelFrame,
        spec: BlurSpec,
    ): PlacedBlur? = blur(frame, frame.screenBounds, spec)

    /**
     * Shrinks the region [left], [top], [right], [bottom] of an image ([pixels], [width] x
     * [height], stride [width]) into cells of about [cell] pixels, then smooths it [passes] times.
     */
    fun shrink(
        pixels: IntArray,
        width: Int,
        height: Int,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        cell: Float,
        passes: Int,
    ): BlurPatch? {
        val w = right - left
        val h = bottom - top
        if (w < 1f || h < 1f || cell <= 0f) return null
        val columns = (w / cell).roundToInt().coerceIn(1, MAX_CELLS)
        val rows = (h / cell).roundToInt().coerceIn(1, MAX_CELLS)
        val cw = w / columns
        val ch = h / rows
        val sx = cw.toInt().coerceIn(1, SAMPLES)
        val sy = ch.toInt().coerceIn(1, SAMPLES)
        val n = columns * rows
        val r = IntArray(n)
        val g = IntArray(n)
        val b = IntArray(n)
        val count = sx * sy
        for (row in 0 until rows) {
            for (col in 0 until columns) {
                var sr = 0
                var sg = 0
                var sb = 0
                for (j in 0 until sy) {
                    val y = (top + (row + (j + 0.5f) / sy) * ch).toInt().coerceIn(0, height - 1)
                    val line = y * width
                    for (i in 0 until sx) {
                        val x = (left + (col + (i + 0.5f) / sx) * cw).toInt().coerceIn(0, width - 1)
                        val p = pixels[line + x]
                        sr += p shr 16 and 0xFF
                        sg += p shr 8 and 0xFF
                        sb += p and 0xFF
                    }
                }
                val k = row * columns + col
                r[k] = sr / count
                g[k] = sg / count
                b[k] = sb / count
            }
        }
        val scratch = IntArray(n)
        repeat(passes) {
            smooth(r, columns, rows, scratch)
            smooth(g, columns, rows, scratch)
            smooth(b, columns, rows, scratch)
        }
        val out = IntArray(n) { OPAQUE or (r[it] shl 16) or (g[it] shl 8) or b[it] }
        return BlurPatch(columns, rows, out)
    }

    /** One 1-2-1 pass across, then down. Edges repeat their last cell. */
    private fun smooth(
        c: IntArray,
        columns: Int,
        rows: Int,
        scratch: IntArray,
    ) {
        for (row in 0 until rows) {
            val o = row * columns
            for (col in 0 until columns) {
                val l = c[o + maxOf(col - 1, 0)]
                val rr = c[o + minOf(col + 1, columns - 1)]
                scratch[o + col] = (l + 2 * c[o + col] + rr + 2) / 4
            }
        }
        for (row in 0 until rows) {
            val up = maxOf(row - 1, 0) * columns
            val down = minOf(row + 1, rows - 1) * columns
            val o = row * columns
            for (col in 0 until columns) c[o + col] = (scratch[up + col] + 2 * scratch[o + col] + scratch[down + col] + 2) / 4
        }
    }

    private const val OPAQUE = -0x1000000
}

/** Decision 0061: which blur a hidden person's cover shows after a check. Pure. */
internal object PersonBlur {
    /**
     * [box] is where the cover goes now. A fresh blur from this frame moves with the box. Without
     * one (the frame showed our cover, Android 11 to 13), the cover keeps its [previous] blur.
     */
    fun next(
        person: HiddenPerson,
        box: BoundingBox,
        previous: Patch?,
        blurred: Boolean,
    ): PlacedBlur? {
        if (!blurred) return null
        person.blur?.let { return it.shifted(box.left - person.box.left, box.top - person.box.top) }
        val old = previous?.blur ?: return null
        return old.shifted(box.left - previous.box.left, box.top - previous.box.top)
    }
}
