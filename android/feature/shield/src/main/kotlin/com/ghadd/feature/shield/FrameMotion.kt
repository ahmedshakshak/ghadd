package com.ghadd.feature.shield

import com.ghadd.core.detection.PixelFrame
import com.ghadd.core.model.BoundingBox
import kotlin.math.abs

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
 * Remembers the last analyzed frame, so an unchanged screen skips the models (decision 0039).
 * Exact comparison: a hash could hide a new person. Inference thread only.
 */
internal class FrameMemory {
    private var pixels = IntArray(0)
    private var width = 0
    private var height = 0
    private var left = 0f
    private var top = 0f
    private var scale = 0f
    private var overlay = false
    private var valid = false

    /** True when [frame] equals the last frame passed here. Remembers [frame] when it differs. */
    fun matchesLast(frame: PixelFrame): Boolean {
        val n = frame.width * frame.height
        val same =
            valid &&
                width == frame.width &&
                height == frame.height &&
                left == frame.screenLeft &&
                top == frame.screenTop &&
                scale == frame.screenScale &&
                overlay == frame.includesOverlay &&
                samePixels(frame.pixels, n)
        if (!same) {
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
        return same
    }

    fun forget() {
        valid = false
    }

    private fun samePixels(
        other: IntArray,
        n: Int,
    ): Boolean {
        // Middle rows first: they change on most scrolls and content updates.
        val half = n / 2
        for (i in half until n) if (pixels[i] != other[i]) return false
        for (i in 0 until half) if (pixels[i] != other[i]) return false
        return true
    }
}
