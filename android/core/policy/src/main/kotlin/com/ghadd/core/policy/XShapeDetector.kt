package com.ghadd.core.policy

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * An X glyph in a gray image, or the best near miss. Image pixels; [right] and [bottom] are
 * exclusive.
 */
data class XMatch(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    /** 0 to 1: the weaker diagonal's coverage, times the share of the midlines left empty. */
    val score: Float,
    /** Every rule of an X held. */
    val found: Boolean,
) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
}

/**
 * Finds X close glyphs: two crossing diagonals. Used on the corners of a covered ad when no close
 * button has a label (decision 0014, phone review item 27).
 *
 * Steps, for each neighbourhood size in `scales` and for light and dark glyphs:
 * 1. A pixel is glyph when it is [LOCAL_CONTRAST] gray levels lighter (or darker) than the mean of
 *    its neighbourhood. So an X on a photo, inside a filled circle or a ring, still stands out.
 * 2. Glyph pixels are grouped into 8-connected shapes. A shape that touches the image border is cut
 *    off and skipped.
 * 3. A shape must be roughly square, thinly filled, and [MIN_CONTRAST] gray levels off the pixels
 *    around it.
 * 4. Both diagonals of its box must be mostly glyph; the vertical and horizontal midlines, away from
 *    the centre, mostly empty. This rejects a plus, arrows, chevrons, letters, rings and filled shapes.
 * 5. A shape that fails is tried again on its inner part, so an X joined to a ring around it is found.
 */
object XShapeDetector {
    const val MIN_SIDE = 8
    const val MAX_SIDE = 512

    /** A pixel is glyph when it differs this much from its neighbourhood's mean. */
    private const val LOCAL_CONTRAST = 24

    /** Least gray-level spread between a glyph and the pixels around it. */
    private const val MIN_CONTRAST = 48

    /** In [best], the glyph box must cover at least this share of the patch's shorter side. */
    private const val MIN_GLYPH_SHARE = 0.25f

    /** Smaller shapes cannot show two diagonals. */
    private const val MIN_GLYPH_PX = 6
    private const val MAX_ASPECT = 1.6f
    private const val MIN_FILL = 0.08f

    /** Bold glyphs fill up to about half their box; filled shapes fill more. */
    private const val MAX_FILL = 0.55f

    private const val SAMPLES = 24
    private const val MIN_DIAGONAL_COVERAGE = 0.8f
    private const val MAX_MIDLINE_COVERAGE = 0.3f

    /**
     * Midline samples closer than this share of the box to its centre are skipped: the strokes cross
     * there. Thick strokes on a small glyph widen the gap, up to [MAX_CENTRE_GAP].
     */
    private const val MIDLINE_CENTRE_GAP = 0.2f
    private const val MAX_CENTRE_GAP = 0.3f

    /** A shape that fails is tried again inside these insets of its box: an X joined to a ring. */
    private val INNER_INSETS = floatArrayOf(0.15f, 0.25f)

    /** Buffers for [find], reused between calls. Not thread-safe: one per thread. */
    class Workspace {
        internal var integral = IntArray(0)
        internal var labels = IntArray(0)
        internal var stack = IntArray(0)

        internal fun ensure(
            width: Int,
            height: Int,
        ) {
            val n = width * height
            if (labels.size < n) {
                labels = IntArray(n)
                stack = IntArray(n)
            }
            val m = (width + 1) * (height + 1)
            if (integral.size < m) integral = IntArray(m)
        }
    }

    /** True when the patch shows an X that spans most of it. [pixels] are gray levels 0 to 255, row by row. */
    fun isXShape(
        pixels: IntArray,
        width: Int,
        height: Int,
    ): Boolean = best(pixels, width, height)?.found == true

    /** The best X in a patch whose glyph spans at least a quarter of its shorter side, or null. */
    fun best(
        pixels: IntArray,
        width: Int,
        height: Int,
    ): XMatch? {
        checkSize(pixels, width, height)
        val minGlyph = maxOf(MIN_GLYPH_PX, ceil(MIN_GLYPH_SHARE * minOf(width, height)).toInt())
        return find(pixels, width, height, intArrayOf(maxOf(width, height)), minGlyph, maxOf(width, height))
    }

    /**
     * The best X glyph in [pixels] (gray levels 0 to 255, row by row) between [minGlyph] and
     * [maxGlyph] pixels across, or the best near miss, or null when no shape passes the size, fill
     * and contrast rules. [scales] are the neighbourhood sizes each pixel is compared with, about the
     * size of the glyphs looked for.
     */
    fun find(
        pixels: IntArray,
        width: Int,
        height: Int,
        scales: IntArray,
        minGlyph: Int,
        maxGlyph: Int,
        work: Workspace = Workspace(),
    ): XMatch? {
        checkSize(pixels, width, height)
        require(scales.isNotEmpty() && scales.all { it > 0 }) { "scales must be positive" }
        work.ensure(width, height)
        val image = Image(pixels, width, height, work, maxOf(MIN_GLYPH_PX, minGlyph), maxGlyph)
        image.integrate()
        var best: XMatch? = null
        for (scale in scales) {
            for (light in booleanArrayOf(true, false)) {
                best = better(best, image.search(maxOf(1, scale / 2), light))
            }
        }
        return best
    }

    private fun checkSize(
        pixels: IntArray,
        width: Int,
        height: Int,
    ) {
        require(width in MIN_SIDE..MAX_SIDE && height in MIN_SIDE..MAX_SIDE) { "patch size out of range: ${width}x$height" }
        require(pixels.size >= width * height) { "pixels.size must be at least width * height" }
    }

    /** Found beats not found; then the higher score. */
    private fun better(
        a: XMatch?,
        b: XMatch?,
    ): XMatch? =
        when {
            a == null -> b
            b == null -> a
            a.found != b.found -> if (b.found) b else a
            b.score > a.score -> b
            else -> a
        }

    private class Image(
        val pixels: IntArray,
        val width: Int,
        val height: Int,
        work: Workspace,
        val minGlyph: Int,
        val maxGlyph: Int,
    ) {
        private val integral = work.integral
        private val labels = work.labels
        private val stack = work.stack

        /** Summed-area table: (width + 1) x (height + 1), so any box's mean costs four reads. */
        fun integrate() {
            val stride = width + 1
            for (x in 0..width) integral[x] = 0
            for (y in 0 until height) {
                var row = 0
                integral[(y + 1) * stride] = 0
                for (x in 0 until width) {
                    row += pixels[y * width + x]
                    integral[(y + 1) * stride + x + 1] = integral[y * stride + x + 1] + row
                }
            }
        }

        /** Labels glyph shapes for one neighbourhood [radius] and polarity, and returns the best X among them. */
        fun search(
            radius: Int,
            light: Boolean,
        ): XMatch? {
            val n = width * height
            for (i in 0 until n) labels[i] = if (isGlyph(i % width, i / width, radius, light)) MASKED else 0
            var next = 1
            var best: XMatch? = null
            for (start in 0 until n) {
                if (labels[start] != MASKED) continue
                val shape = fill(start, next)
                if (!shape.touchesBorder) best = better(best, judge(next, shape))
                next++
            }
            return best
        }

        private fun isGlyph(
            x: Int,
            y: Int,
            radius: Int,
            light: Boolean,
        ): Boolean {
            val x0 = maxOf(0, x - radius)
            val x1 = minOf(width, x + radius + 1)
            val y0 = maxOf(0, y - radius)
            val y1 = minOf(height, y + radius + 1)
            val stride = width + 1
            val sum = integral[y1 * stride + x1] - integral[y0 * stride + x1] - integral[y1 * stride + x0] + integral[y0 * stride + x0]
            val area = (x1 - x0) * (y1 - y0)
            val diff = pixels[y * width + x] * area - sum
            return (if (light) diff else -diff) >= LOCAL_CONTRAST * area
        }

        /** 8-connected flood fill of the shape at [start] with [label]. */
        private fun fill(
            start: Int,
            label: Int,
        ): Box {
            var top = 0
            stack[top++] = start
            labels[start] = label
            val box = Box()
            while (top > 0) {
                val i = stack[--top]
                val x = i % width
                val y = i / width
                box.add(x, y)
                for (dy in -1..1) {
                    val yy = y + dy
                    if (yy < 0 || yy >= height) continue
                    for (dx in -1..1) {
                        val xx = x + dx
                        if (xx < 0 || xx >= width) continue
                        val j = yy * width + xx
                        if (labels[j] == MASKED) {
                            labels[j] = label
                            stack[top++] = j
                        }
                    }
                }
            }
            box.touchesBorder = box.left == 0 || box.top == 0 || box.right == width - 1 || box.bottom == height - 1
            return box
        }

        /** The X test on [shape]; if it fails, again on its inner parts. */
        private fun judge(
            label: Int,
            shape: Box,
        ): XMatch? {
            val w = shape.right - shape.left + 1
            val h = shape.bottom - shape.top + 1
            // Too small for an X, or too large even for its inner part.
            if (maxOf(w, h) < minGlyph || maxOf(w, h) > 2 * maxGlyph) return null
            var best = test(label, shape.left, shape.top, shape.right, shape.bottom)
            if (best?.found == true) return best
            for (inset in INNER_INSETS) {
                val dx = (w * inset).roundToInt()
                val dy = (h * inset).roundToInt()
                if (w - 2 * dx < minGlyph || h - 2 * dy < minGlyph) break
                best = better(best, test(label, shape.left + dx, shape.top + dy, shape.right - dx, shape.bottom - dy))
            }
            return best
        }

        /** The X rules on the pixels of [label] inside the inclusive box [l], [t], [r], [b]. */
        private fun test(
            label: Int,
            l: Int,
            t: Int,
            r: Int,
            b: Int,
        ): XMatch? {
            val tight = Box()
            var glyphSum = 0L
            for (y in t..b) {
                for (x in l..r) {
                    if (labels[y * width + x] != label) continue
                    tight.add(x, y)
                    glyphSum += pixels[y * width + x]
                }
            }
            if (tight.count == 0) return null
            val boxWidth = tight.right - tight.left + 1
            val boxHeight = tight.bottom - tight.top + 1
            val side = minOf(boxWidth, boxHeight)
            if (side < minGlyph || maxOf(boxWidth, boxHeight) > maxGlyph) return null
            val aspect = boxWidth.toFloat() / boxHeight
            if (aspect > MAX_ASPECT || aspect < 1f / MAX_ASPECT) return null
            val fill = tight.count.toFloat() / (boxWidth * boxHeight)
            if (fill < MIN_FILL || fill > MAX_FILL) return null
            if (!contrasts(label, tight, glyphSum)) return null
            val radius = maxOf(1, (side * 0.08f).roundToInt())
            val d1 = coverage(label, tight, tight.left, tight.top, tight.right, tight.bottom, radius, centreGap = 0f)
            val d2 = coverage(label, tight, tight.right, tight.top, tight.left, tight.bottom, radius, centreGap = 0f)
            val cx = (tight.left + tight.right) / 2
            val cy = (tight.top + tight.bottom) / 2
            // Two diagonal strokes of width w hold about 2 * w * diagonal pixels. Near the centre a
            // 45 degree stroke reaches the midline within w / sqrt 2, plus the rounded centre.
            // Midlines are sampled at the exact pixel: a plus or a letter's stem still sits on them.
            val stroke = tight.count / (2f * hypot(boxWidth.toFloat(), boxHeight.toFloat()))
            val gap = ((stroke / SQRT_2 + 1.5f) / maxOf(1, side - 1)).coerceIn(MIDLINE_CENTRE_GAP, MAX_CENTRE_GAP)
            val vertical = coverage(label, tight, cx, tight.top, cx, tight.bottom, 0, gap)
            val horizontal = coverage(label, tight, tight.left, cy, tight.right, cy, 0, gap)
            val found =
                d1 >= MIN_DIAGONAL_COVERAGE &&
                    d2 >= MIN_DIAGONAL_COVERAGE &&
                    vertical <= MAX_MIDLINE_COVERAGE &&
                    horizontal <= MAX_MIDLINE_COVERAGE
            val score = minOf(d1, d2) * (1f - maxOf(vertical, horizontal))
            return XMatch(tight.left, tight.top, tight.right + 1, tight.bottom + 1, score, found)
        }

        /** The glyph's mean gray level against the other pixels in its box, grown by one pixel. */
        private fun contrasts(
            label: Int,
            box: Box,
            glyphSum: Long,
        ): Boolean {
            var otherSum = 0L
            var others = 0
            for (y in maxOf(0, box.top - 1)..minOf(height - 1, box.bottom + 1)) {
                for (x in maxOf(0, box.left - 1)..minOf(width - 1, box.right + 1)) {
                    if (labels[y * width + x] == label) continue
                    otherSum += pixels[y * width + x]
                    others++
                }
            }
            if (others == 0) return false
            return abs(glyphSum.toFloat() / box.count - otherSum.toFloat() / others) >= MIN_CONTRAST
        }

        /**
         * Share of [SAMPLES] points on the segment with glyph of [label] within [radius], inside
         * [box]. Points within [centreGap] (a share of the segment) of its middle are skipped.
         */
        private fun coverage(
            label: Int,
            box: Box,
            x0: Int,
            y0: Int,
            x1: Int,
            y1: Int,
            radius: Int,
            centreGap: Float,
        ): Float {
            var hits = 0
            var counted = 0
            for (i in 0 until SAMPLES) {
                val t = i / (SAMPLES - 1f)
                if (abs(t - 0.5f) < centreGap) continue
                counted++
                val x = (x0 + t * (x1 - x0)).roundToInt()
                val y = (y0 + t * (y1 - y0)).roundToInt()
                if (near(label, box, x, y, radius)) hits++
            }
            return hits.toFloat() / counted
        }

        private fun near(
            label: Int,
            box: Box,
            x: Int,
            y: Int,
            radius: Int,
        ): Boolean {
            for (yy in maxOf(box.top, y - radius)..minOf(box.bottom, y + radius)) {
                for (xx in maxOf(box.left, x - radius)..minOf(box.right, x + radius)) {
                    if (labels[yy * width + xx] == label) return true
                }
            }
            return false
        }
    }

    /** Bounds of a shape, inclusive, and its pixel count. */
    private class Box {
        var left = Int.MAX_VALUE
        var top = Int.MAX_VALUE
        var right = Int.MIN_VALUE
        var bottom = Int.MIN_VALUE
        var count = 0
        var touchesBorder = false

        fun add(
            x: Int,
            y: Int,
        ) {
            if (x < left) left = x
            if (x > right) right = x
            if (y < top) top = y
            if (y > bottom) bottom = y
            count++
        }
    }

    /** Glyph pixel not labelled yet. Labels count up from 1. */
    private const val MASKED = -1

    private const val SQRT_2 = 1.4142135f
}
