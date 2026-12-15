package com.ghadd.core.policy

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Says whether a small grayscale patch looks like an X close glyph: two crossing diagonals.
 * Used on the corners of a covered ad when no close button has a label (decision 0014).
 *
 * Steps:
 * 1. Split pixels into glyph and background at the mid-range. The border's majority is background,
 *    so dark-on-light and light-on-dark both work.
 * 2. Take the glyph's bounding box. It must be roughly square and thinly filled.
 * 3. Both diagonals of the box must be mostly glyph.
 * 4. The vertical and horizontal midlines, away from the centre, must be mostly empty.
 *    This rejects a plus, a filled shape and noise.
 *
 * Limits: an X inside a ring or filled circle may fail; pass the inner crop instead.
 */
object XShapeDetector {
    const val MIN_SIDE = 8
    const val MAX_SIDE = 512

    /** Least gray-level spread between glyph and background. */
    private const val MIN_CONTRAST = 48

    /** The glyph box must cover at least this share of the patch's shorter side. */
    private const val MIN_GLYPH_SHARE = 0.25f
    private const val MAX_ASPECT = 1.6f
    private const val MIN_FILL = 0.08f

    /** Bold glyphs fill up to about half their box; noise and filled shapes fill more, and fail the midline test. */
    private const val MAX_FILL = 0.5f

    private const val SAMPLES = 24
    private const val MIN_DIAGONAL_COVERAGE = 0.8f
    private const val MAX_MIDLINE_COVERAGE = 0.3f

    /** Midline samples closer than this share of the box to its centre are skipped: the strokes cross there. */
    private const val MIDLINE_CENTRE_GAP = 0.2f

    /** [pixels] are gray levels 0 to 255, row by row. */
    fun isXShape(
        pixels: IntArray,
        width: Int,
        height: Int,
    ): Boolean {
        require(width in MIN_SIDE..MAX_SIDE && height in MIN_SIDE..MAX_SIDE) { "patch size out of range: ${width}x$height" }
        require(pixels.size == width * height) { "pixels.size must be width * height" }
        val glyph = glyphMask(pixels, width, height) ?: return false
        val box = GlyphBox.of(glyph, width, height) ?: return false
        if (!box.isPlausible(glyph, width, height)) return false
        val radius = maxOf(1, (box.side * 0.08f).roundToInt())
        val diagonal1 = coverage(glyph, width, box.left, box.top, box.right, box.bottom, radius, skipCentre = false)
        val diagonal2 = coverage(glyph, width, box.right, box.top, box.left, box.bottom, radius, skipCentre = false)
        if (diagonal1 < MIN_DIAGONAL_COVERAGE || diagonal2 < MIN_DIAGONAL_COVERAGE) return false
        val cx = (box.left + box.right) / 2
        val cy = (box.top + box.bottom) / 2
        val vertical = coverage(glyph, width, cx, box.top, cx, box.bottom, 1, skipCentre = true)
        val horizontal = coverage(glyph, width, box.left, cy, box.right, cy, 1, skipCentre = true)
        return vertical <= MAX_MIDLINE_COVERAGE && horizontal <= MAX_MIDLINE_COVERAGE
    }

    private fun glyphMask(
        pixels: IntArray,
        width: Int,
        height: Int,
    ): BooleanArray? {
        var min = Int.MAX_VALUE
        var max = Int.MIN_VALUE
        for (p in pixels) {
            if (p < min) min = p
            if (p > max) max = p
        }
        if (max - min < MIN_CONTRAST) return null
        val threshold = (min + max) / 2
        var brightBorder = 0
        var border = 0
        for (y in 0 until height) {
            for (x in 0 until width) {
                if (x == 0 || y == 0 || x == width - 1 || y == height - 1) {
                    border++
                    if (pixels[y * width + x] > threshold) brightBorder++
                }
            }
        }
        val glyphIsBright = brightBorder * 2 < border
        return BooleanArray(pixels.size) { (pixels[it] > threshold) == glyphIsBright }
    }

    /** Share of [SAMPLES] points on the segment that have glyph within [radius]. */
    private fun coverage(
        glyph: BooleanArray,
        width: Int,
        x0: Int,
        y0: Int,
        x1: Int,
        y1: Int,
        radius: Int,
        skipCentre: Boolean,
    ): Float {
        val height = glyph.size / width
        var hits = 0
        var counted = 0
        for (i in 0 until SAMPLES) {
            val t = i / (SAMPLES - 1f)
            if (skipCentre && abs(t - 0.5f) < MIDLINE_CENTRE_GAP) continue
            counted++
            val x = (x0 + t * (x1 - x0)).roundToInt()
            val y = (y0 + t * (y1 - y0)).roundToInt()
            if (hasGlyphNear(glyph, width, height, x, y, radius)) hits++
        }
        return hits.toFloat() / counted
    }

    private fun hasGlyphNear(
        glyph: BooleanArray,
        width: Int,
        height: Int,
        x: Int,
        y: Int,
        radius: Int,
    ): Boolean {
        for (yy in maxOf(0, y - radius)..minOf(height - 1, y + radius)) {
            for (xx in maxOf(0, x - radius)..minOf(width - 1, x + radius)) {
                if (glyph[yy * width + xx]) return true
            }
        }
        return false
    }

    private class GlyphBox(
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int,
    ) {
        val boxWidth get() = right - left + 1
        val boxHeight get() = bottom - top + 1
        val side get() = minOf(boxWidth, boxHeight)

        fun isPlausible(
            glyph: BooleanArray,
            width: Int,
            height: Int,
        ): Boolean {
            if (side < MIN_GLYPH_SHARE * minOf(width, height)) return false
            val aspect = boxWidth.toFloat() / boxHeight
            if (aspect > MAX_ASPECT || aspect < 1f / MAX_ASPECT) return false
            var filled = 0
            for (y in top..bottom) for (x in left..right) if (glyph[y * width + x]) filled++
            val fill = filled.toFloat() / (boxWidth * boxHeight)
            return fill in MIN_FILL..MAX_FILL
        }

        companion object {
            fun of(
                glyph: BooleanArray,
                width: Int,
                height: Int,
            ): GlyphBox? {
                var left = width
                var top = height
                var right = -1
                var bottom = -1
                for (y in 0 until height) {
                    for (x in 0 until width) {
                        if (!glyph[y * width + x]) continue
                        if (x < left) left = x
                        if (x > right) right = x
                        if (y < top) top = y
                        if (y > bottom) bottom = y
                    }
                }
                return if (right < 0) null else GlyphBox(left, top, right, bottom)
            }
        }
    }
}
