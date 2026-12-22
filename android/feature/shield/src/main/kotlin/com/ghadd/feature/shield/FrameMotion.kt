package com.ghadd.feature.shield

import com.ghadd.core.detection.PixelFrame
import com.ghadd.core.model.BoundingBox
import kotlin.math.abs
import kotlin.math.floor

/**
 * How the content moved between two analyzed frames, in screen pixels (decision 0039).
 * [region] is the scrolled view; null means the whole window. [known] is false when a scroll's
 * distance is unknown, or when two unrelated views scrolled.
 */
internal data class FrameMotion(
    val dx: Float = 0f,
    val dy: Float = 0f,
    val region: BoundingBox? = null,
    val known: Boolean = true,
) {
    val isNone: Boolean get() = known && dx == 0f && dy == 0f

    /** A move of at least [LARGE_SHARE] of the scrolled region, or of [extent] when it is unknown. */
    fun isLarge(extent: BoundingBox): Boolean {
        val area = region ?: extent
        return abs(dy) >= area.height * LARGE_SHARE || abs(dx) >= area.width * LARGE_SHARE
    }

    /** True when a box from the last frame can still be placed: no move, or a small known one. */
    fun placeable(extent: BoundingBox): Boolean = known && !isLarge(extent)

    /** This move, then [next]. */
    fun then(next: FrameMotion): FrameMotion =
        when {
            next.isNone -> this
            isNone -> next
            known && next.known && sameRegion(region, next.region) ->
                FrameMotion(dx + next.dx, dy + next.dy, region ?: next.region, known = true)
            else -> unknown(if (region == null || next.region == null) null else union(region, next.region))
        }

    companion object {
        val NONE = FrameMotion()

        /** A move of a third of the view or more is large: boxes from before it are not kept. */
        const val LARGE_SHARE = 1f / 3f

        /** Two views are the same scroller when they overlap by half of the smaller one. */
        const val SAME_REGION_OVERLAP = 0.5f

        fun unknown(region: BoundingBox?): FrameMotion = FrameMotion(region = region, known = false)

        fun sameRegion(
            a: BoundingBox?,
            b: BoundingBox?,
        ): Boolean {
            if (a == null || b == null) return true
            val smaller = minOf(a.area, b.area)
            return smaller > 0f && a.intersection(b) / smaller >= SAME_REGION_OVERLAP
        }

        fun union(
            a: BoundingBox,
            b: BoundingBox,
        ): BoundingBox = BoundingBox(minOf(a.left, b.left), minOf(a.top, b.top), maxOf(a.right, b.right), maxOf(a.bottom, b.bottom))
    }
}

/**
 * Remembers the last two analyzed frames (decision 0039): an unchanged screen skips the models,
 * and a missed person keeps their cover only while the pixels under it stay the same.
 * Exact comparison for the skip: a hash could hide a new person. Inference thread only.
 */
internal class FrameMemory {
    private class Snapshot {
        var pixels = IntArray(0)
        var width = 0
        var height = 0
        var left = 0f
        var top = 0f
        var scale = 0f
        var overlay = false
        var valid = false

        fun sameGeometry(frame: PixelFrame): Boolean =
            valid &&
                width == frame.width &&
                height == frame.height &&
                left == frame.screenLeft &&
                top == frame.screenTop &&
                scale == frame.screenScale &&
                overlay == frame.includesOverlay

        fun sameGeometry(other: Snapshot): Boolean =
            valid &&
                other.valid &&
                width == other.width &&
                height == other.height &&
                left == other.left &&
                top == other.top &&
                scale == other.scale

        fun store(frame: PixelFrame) {
            val n = frame.width * frame.height
            if (pixels.size < n) pixels = IntArray(n)
            System.arraycopy(frame.pixels, 0, pixels, 0, n)
            width = frame.width
            height = frame.height
            left = frame.screenLeft
            top = frame.screenTop
            scale = frame.screenScale
            overlay = frame.includesOverlay
            valid = true
        }

        fun gray(index: Int): Int {
            val p = pixels[index]
            return ((p shr 16 and 0xFF) * 77 + (p shr 8 and 0xFF) * 150 + (p and 0xFF) * 29) shr 8
        }
    }

    private var last = Snapshot()
    private var prior = Snapshot()
    private var unchanged = false

    /** True when [frame] equals the last frame passed here. Remembers [frame] when it differs. */
    fun matchesLast(frame: PixelFrame): Boolean {
        unchanged = last.sameGeometry(frame) && samePixels(last.pixels, frame.pixels, frame.width * frame.height)
        if (!unchanged) {
            val spare = prior
            prior = last
            last = spare
            last.store(frame)
        }
        return unchanged
    }

    /**
     * True when the screen under [box] (screen pixels) looks the same in this frame as in the one
     * before: the mean gray difference over a grid of samples is at most [STILL_DIFF].
     */
    fun regionStill(box: BoundingBox): Boolean {
        if (unchanged) return true
        if (!last.sameGeometry(prior)) return false
        val l = ((box.left - last.left) / last.scale).toInt().coerceIn(0, last.width - 1)
        val r = ((box.right - last.left) / last.scale).toInt().coerceIn(0, last.width - 1)
        val t = ((box.top - last.top) / last.scale).toInt().coerceIn(0, last.height - 1)
        val b = ((box.bottom - last.top) / last.scale).toInt().coerceIn(0, last.height - 1)
        if (r <= l || b <= t) return false
        var total = 0L
        for (gy in 0 until GRID) {
            val y = t + (b - t) * (2 * gy + 1) / (2 * GRID)
            for (gx in 0 until GRID) {
                val x = l + (r - l) * (2 * gx + 1) / (2 * GRID)
                val i = y * last.width + x
                total += abs(last.gray(i) - prior.gray(i))
            }
        }
        return total <= STILL_DIFF * GRID * GRID
    }

    private val sampleX = IntArray(GRID)
    private val sampleY = IntArray(GRID)
    private val sampleGray = IntArray(GRID * GRID)
    private var followCosts = FloatArray(0)

    /**
     * Where the picture inside [box] (screen pixels, in the frame before) is in this frame, or null
     * when it is not there (decision 0039, amended 2026-12-22). [motion] is what the scroll events said:
     * it gives the direction and widens the search, but the pixels decide. The best place must look the
     * same, and clearly better than every other place: a plain or repeating picture gives null.
     */
    fun follow(
        box: BoundingBox,
        motion: FrameMotion,
    ): BoundingBox? {
        if (unchanged) return box
        // Android 11 to 13: our own cover is in the picture.
        if (!last.sameGeometry(prior) || last.overlay || prior.overlay) return null
        for (i in 0 until GRID) {
            val share = (2 * i + 1) / (2f * GRID)
            sampleX[i] = floor((box.left + box.width * share - prior.left) / prior.scale).toInt()
            sampleY[i] = floor((box.top + box.height * share - prior.top) / prior.scale).toInt()
        }
        for (gy in 0 until GRID) {
            for (gx in 0 until GRID) {
                val inside = sampleX[gx] in 0 until prior.width && sampleY[gy] in 0 until prior.height
                sampleGray[gy * GRID + gx] = if (inside) prior.gray(sampleY[gy] * prior.width + sampleX[gx]) else -1
            }
        }
        val sideways = abs(motion.dx) > abs(motion.dy)
        val told = (if (sideways) motion.dx else motion.dy) / last.scale
        val reach = FOLLOW_REACH / last.scale
        val from = (minOf(0f, told) - reach).toInt()
        val count = (maxOf(0f, told) + reach).toInt() - from + 1
        if (followCosts.size < count) followCosts = FloatArray(count)
        var best = 0
        for (i in 0 until count) {
            followCosts[i] = if (sideways) costAt(from + i, 0) else costAt(0, from + i)
            if (followCosts[i] < followCosts[best]) best = i
        }
        val cost = followCosts[best]
        if (cost > FOLLOW_DIFF) return null
        val near = FOLLOW_NEAR / last.scale
        val clearlyWorse = maxOf(FOLLOW_CLEAR_SHARE * cost, FOLLOW_CLEAR_DIFF)
        for (i in 0 until count) if (abs(i - best) > near && followCosts[i] < clearlyWorse) return null
        val shift = (from + best) * last.scale
        val dx = if (sideways) shift else 0f
        val dy = if (sideways) 0f else shift
        return BoundingBox(box.left + dx, box.top + dy, box.right + dx, box.bottom + dy)
    }

    /** Mean gray difference of the samples moved by ([dx], [dy]) cells. Under half of them on screen: no match. */
    private fun costAt(
        dx: Int,
        dy: Int,
    ): Float {
        var total = 0
        var n = 0
        for (gy in 0 until GRID) {
            val y = sampleY[gy] + dy
            if (y !in 0 until last.height) continue
            for (gx in 0 until GRID) {
                val x = sampleX[gx] + dx
                val before = sampleGray[gy * GRID + gx]
                if (before < 0 || x !in 0 until last.width) continue
                total += abs(last.gray(y * last.width + x) - before)
                n++
            }
        }
        return if (n * 2 >= GRID * GRID) total.toFloat() / n else Float.MAX_VALUE
    }

    fun forget() {
        last.valid = false
        prior.valid = false
        unchanged = false
    }

    private var rowsBefore = FloatArray(0)
    private var rowsNow = FloatArray(0)
    private var columnsBefore = FloatArray(0)
    private var columnsNow = FloatArray(0)

    /**
     * Item 24, layer 3: how the content inside [region] (screen pixels) moved from the frame before
     * the last one to the last one ([ShiftEstimator]). [ImageShift.NONE] when the last frame repeated
     * the one before. Null when the two frames cannot be compared: another size or place, our own
     * covers in them (Android 11 to 13), or a view too small to measure.
     */
    fun shift(region: BoundingBox): ImageShift? {
        if (unchanged) return ImageShift.NONE
        if (!last.sameGeometry(prior) || last.overlay || prior.overlay) return null
        val start = System.nanoTime()
        val l = ((region.left - last.left) / last.scale).toInt().coerceIn(0, last.width)
        val r = ((region.right - last.left) / last.scale).toInt().coerceIn(0, last.width)
        val t = ((region.top - last.top) / last.scale).toInt().coerceIn(0, last.height)
        val b = ((region.bottom - last.top) / last.scale).toInt().coerceIn(0, last.height)
        val h = b - t
        val w = r - l
        if (h < MIN_SHIFT_CELLS || w < MIN_SHIFT_CELLS) return null
        if (rowsNow.size < h) {
            rowsBefore = FloatArray(h)
            rowsNow = FloatArray(h)
        }
        ShiftEstimator.rows(prior.pixels, prior.width, l, t, r, b, rowsBefore)
        ShiftEstimator.rows(last.pixels, last.width, l, t, r, b, rowsNow)
        val vertical = ShiftEstimator.align(rowsBefore, rowsNow, h, (h * MAX_SHIFT_SHARE).toInt()) ?: return null
        // Columns over the rows both frames show after the vertical move: a carousel moves sideways.
        val dy = kotlin.math.round(vertical.shift).toInt()
        val top = t + maxOf(0, dy)
        val bottom = b + minOf(0, dy)
        var dx = 0f
        if (bottom - top >= MIN_SHIFT_CELLS) {
            if (columnsNow.size < w) {
                columnsBefore = FloatArray(w)
                columnsNow = FloatArray(w)
            }
            ShiftEstimator.columns(prior.pixels, prior.width, l, top - dy, r, bottom - dy, columnsBefore)
            ShiftEstimator.columns(last.pixels, last.width, l, top, r, bottom, columnsNow)
            val horizontal = ShiftEstimator.align(columnsBefore, columnsNow, w, (w * MAX_SHIFT_SHARE).toInt())
            if (horizontal != null && horizontal.confident) dx = horizontal.shift
        }
        return ImageShift(dx * last.scale, vertical.shift * last.scale, vertical.confident, vertical.cost, System.nanoTime() - start)
    }

    private fun samePixels(
        stored: IntArray,
        other: IntArray,
        n: Int,
    ): Boolean {
        // Middle rows first: they change on most scrolls and content updates.
        val half = n / 2
        for (i in half until n) if (stored[i] != other[i]) return false
        for (i in 0 until half) if (stored[i] != other[i]) return false
        return true
    }

    companion object {
        /** Samples per side of the grid that compares a box between two frames. */
        const val GRID = 16

        /** Mean gray difference, 0 to 255, below which a box counts as unchanged. */
        const val STILL_DIFF = 10

        /**
         * [follow]: mean gray difference up to which a moved picture is the same one. In the report of
         * 2026-12-22 the right place had 6 to 19, any other place 28 or more.
         */
        const val FOLLOW_DIFF = 20f

        /** [follow]: every other place must differ this many times more than the best one. */
        const val FOLLOW_CLEAR_SHARE = 2f

        /** [follow]: and by at least this much, so a plain picture is never followed. */
        const val FOLLOW_CLEAR_DIFF = 15f

        /** [follow]: screen pixels searched past no move and past the move the scroll events told. */
        const val FOLLOW_REACH = 300f

        /** [follow]: places this close to the best one, in screen pixels, look alike and are not rivals. */
        const val FOLLOW_NEAR = 27f

        /** Item 24: a view under this many frame pixels on a side is too small to measure a shift in. */
        const val MIN_SHIFT_CELLS = 48

        /** Item 24: shifts of up to this share of the view are looked for. */
        const val MAX_SHIFT_SHARE = 0.75f
    }
}
