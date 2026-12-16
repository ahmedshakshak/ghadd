package com.ghadd.core.policy

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

class XShapeDetectorTest {
    /**
     * A synthetic grayscale patch. Shapes are drawn by distance, so strokes have a real width; the
     * smooth versions blend their edges, as anti-aliased glyphs on a phone do.
     */
    private class Patch(
        val width: Int = 32,
        val height: Int = 32,
        background: Int = 20,
    ) {
        val pixels = IntArray(width * height) { background }

        fun line(
            x0: Float,
            y0: Float,
            x1: Float,
            y1: Float,
            stroke: Float = 3f,
            value: Int = 235,
            smooth: Boolean = false,
        ) = paint(value, smooth) { x, y -> stroke / 2 - distanceToSegment(x, y, x0, y0, x1, y1) }

        fun ring(
            radius: Float,
            stroke: Float = 2f,
            value: Int = 235,
            cx: Float = centreX,
            cy: Float = centreY,
            smooth: Boolean = false,
        ) = paint(value, smooth) { x, y -> stroke / 2 - abs(hypot(x - cx, y - cy) - radius) }

        fun disc(
            radius: Float,
            value: Int = 235,
            cx: Float = centreX,
            cy: Float = centreY,
            smooth: Boolean = false,
        ) = paint(value, smooth) { x, y -> radius - hypot(x - cx, y - cy) }

        /** A black disc at [alpha] over what is there: the translucent circle many ads put behind their X. */
        fun shade(
            radius: Float,
            alpha: Float,
            cx: Float = centreX,
            cy: Float = centreY,
        ): Patch {
            for (y in 0 until height) {
                for (x in 0 until width) {
                    if (hypot(x - cx, y - cy) <= radius) pixels[y * width + x] = (pixels[y * width + x] * (1 - alpha)).roundToInt()
                }
            }
            return this
        }

        fun x(
            inset: Float = 4f,
            stroke: Float = 3f,
            value: Int = 235,
            smooth: Boolean = false,
        ): Patch = x(inset, inset, width - 1 - inset, height - 1 - inset, stroke, value, smooth)

        /** An X in the box from ([left], [top]) to ([right], [bottom]). */
        fun x(
            left: Float,
            top: Float,
            right: Float,
            bottom: Float,
            stroke: Float = 3f,
            value: Int = 235,
            smooth: Boolean = false,
        ): Patch {
            line(left, top, right, bottom, stroke, value, smooth)
            line(right, top, left, bottom, stroke, value, smooth)
            return this
        }

        /** A photo-like background: smooth light and shade from [low] to [high], with grain. */
        fun photo(
            seed: Int,
            low: Int,
            high: Int,
        ): Patch {
            val random = Random(seed)
            val phase = random.nextFloat() * 6f
            for (y in 0 until height) {
                for (x in 0 until width) {
                    val wave = (sin(x / 9f + phase) * cos(y / 13f - phase) + 1f) / 2f
                    val grain = random.nextInt(-6, 7)
                    pixels[y * width + x] = (low + wave * (high - low) + grain).roundToInt().coerceIn(0, 255)
                }
            }
            return this
        }

        fun isX() = XShapeDetector.isXShape(pixels, width, height)

        fun find(
            scales: IntArray = intArrayOf(16, 28, 44),
            minGlyph: Int = 6,
            maxGlyph: Int = 48,
        ) = XShapeDetector.find(pixels, width, height, scales, minGlyph, maxGlyph)

        private val centreX get() = (width - 1) / 2f
        private val centreY get() = (height - 1) / 2f

        /** [inside] is how far a point is inside the shape, in pixels; negative outside. */
        private fun paint(
            value: Int,
            smooth: Boolean,
            inside: (Float, Float) -> Float,
        ): Patch {
            for (y in 0 until height) {
                for (x in 0 until width) {
                    val depth = inside(x.toFloat(), y.toFloat())
                    val cover =
                        if (smooth) {
                            (depth + 0.5f).coerceIn(0f, 1f)
                        } else if (depth >= 0f) {
                            1f
                        } else {
                            0f
                        }
                    val i = y * width + x
                    if (cover > 0f) pixels[i] = (pixels[i] + (value - pixels[i]) * cover).roundToInt()
                }
            }
            return this
        }

        private fun distanceToSegment(
            px: Float,
            py: Float,
            x0: Float,
            y0: Float,
            x1: Float,
            y1: Float,
        ): Float {
            val dx = x1 - x0
            val dy = y1 - y0
            val t = (((px - x0) * dx + (py - y0) * dy) / (dx * dx + dy * dy)).coerceIn(0f, 1f)
            return hypot(px - (x0 + t * dx), py - (y0 + t * dy))
        }
    }

    @Test
    fun `light x on dark is an x`() {
        assertTrue(Patch().x().isX())
    }

    @Test
    fun `dark x on light is an x`() {
        assertTrue(Patch(background = 240).x(value = 10).isX())
    }

    @ParameterizedTest
    @ValueSource(floats = [1.5f, 2f, 3f, 4f, 5f])
    fun `thin to bold strokes are an x`(stroke: Float) {
        assertTrue(Patch().x(stroke = stroke).isX())
    }

    @Test
    fun `a small x with padding is an x`() {
        assertTrue(Patch(48, 48).x(inset = 16f, stroke = 2f).isX())
    }

    @Test
    fun `an x in a wide patch is an x`() {
        val patch = Patch(48, 32)
        patch.line(12f, 4f, 36f, 27f)
        patch.line(36f, 4f, 12f, 27f)
        assertTrue(patch.isX())
    }

    // Item 27: the glyphs ads really draw.

    @ParameterizedTest
    @ValueSource(floats = [1.2f, 1.6f, 2.2f])
    fun `a thin anti-aliased x is an x`(stroke: Float) {
        assertTrue(Patch(40, 40).x(inset = 10f, stroke = stroke, smooth = true).isX())
    }

    @Test
    fun `a white x on a dark filled circle on a light background is an x`() {
        val patch = Patch(48, 48, background = 230).disc(radius = 20f, value = 45, smooth = true)
        assertTrue(patch.x(inset = 15f, stroke = 2.5f, value = 250, smooth = true).isX())
    }

    @Test
    fun `a dark x on a light filled circle on a dark background is an x`() {
        val patch = Patch(48, 48, background = 30).disc(radius = 20f, value = 235, smooth = true)
        assertTrue(patch.x(inset = 15f, stroke = 2.5f, value = 25, smooth = true).isX())
    }

    @Test
    fun `an x inside a ring is an x`() {
        val patch = Patch(48, 48).ring(radius = 20f, stroke = 2f, smooth = true)
        assertTrue(patch.x(inset = 15f, stroke = 2f, smooth = true).isX())
    }

    @Test
    fun `an x whose arms touch the ring around it is an x`() {
        val patch = Patch(48, 48).ring(radius = 20f, stroke = 2f)
        // Arms reach the ring at 45 degrees: centre 23.5 plus or minus 20 / sqrt 2.
        assertTrue(patch.x(9.5f, 9.5f, 37.5f, 37.5f, stroke = 2f).isX())
    }

    @ParameterizedTest
    @ValueSource(ints = [1, 2, 3, 4, 5])
    fun `a white x on a dark photo is an x`(seed: Int) {
        val patch = Patch(48, 48).photo(seed, low = 20, high = 110)
        assertTrue(patch.x(inset = 12f, stroke = 2.5f, value = 250, smooth = true).isX())
    }

    @ParameterizedTest
    @ValueSource(ints = [1, 2, 3, 4, 5])
    fun `a dark x on a light photo is an x`(seed: Int) {
        val patch = Patch(48, 48).photo(seed, low = 150, high = 240)
        assertTrue(patch.x(inset = 12f, stroke = 2.5f, value = 15, smooth = true).isX())
    }

    @ParameterizedTest
    @ValueSource(ints = [1, 2, 3, 4, 5])
    fun `a white x on a translucent circle over a busy photo is an x`(seed: Int) {
        val patch = Patch(48, 48).photo(seed, low = 40, high = 250).shade(radius = 21f, alpha = 0.6f)
        assertTrue(patch.x(inset = 15f, stroke = 2.5f, value = 250, smooth = true).isX())
    }

    // What an X is not.

    @Test
    fun `plus is not an x`() {
        val patch = Patch()
        patch.line(15.5f, 4f, 15.5f, 27f)
        patch.line(4f, 15.5f, 27f, 15.5f)
        assertFalse(patch.isX())
    }

    @Test
    fun `a plus scores low and is reported as a miss`() {
        val patch = Patch()
        patch.line(15.5f, 4f, 15.5f, 27f)
        patch.line(4f, 15.5f, 27f, 15.5f)
        val match = XShapeDetector.best(patch.pixels, 32, 32)
        assertNotNull(match)
        assertFalse(match!!.found)
        assertTrue(match.score < 0.3f, "score ${match.score}")
    }

    @Test
    fun `blank is not an x`() {
        assertFalse(Patch(background = 128).isX())
    }

    @Test
    fun `low contrast x is not an x`() {
        assertFalse(Patch(background = 100).x(value = 130).isX())
    }

    @ParameterizedTest
    @ValueSource(ints = [1, 2, 3, 4, 5, 6, 7, 8, 9, 10])
    fun `noise is not an x`(seed: Int) {
        val random = Random(seed)
        val patch = Patch()
        for (i in patch.pixels.indices) patch.pixels[i] = random.nextInt(256)
        assertFalse(patch.isX())
    }

    @ParameterizedTest
    @ValueSource(ints = [1, 2, 3, 4, 5, 6, 7, 8, 9, 10])
    fun `a photo is not an x`(seed: Int) {
        assertFalse(Patch(120, 120).photo(seed, low = 0, high = 255).find().found())
    }

    @Test
    fun `ring is not an x`() {
        assertFalse(Patch().ring(radius = 12f).isX())
    }

    @Test
    fun `filled circle is not an x`() {
        assertFalse(Patch().disc(radius = 12f).isX())
    }

    @Test
    fun `a single slash is not an x`() {
        assertFalse(Patch().line(4f, 4f, 27f, 27f).isX())
    }

    @Test
    fun `filled square is not an x`() {
        val patch = Patch()
        for (y in 6..25) for (x in 6..25) patch.pixels[y * 32 + x] = 235
        assertFalse(patch.isX())
    }

    @Test
    fun `a dash is not an x`() {
        assertFalse(Patch().line(4f, 15.5f, 27f, 15.5f).isX())
    }

    @Test
    fun `a tiny speck is not an x`() {
        assertFalse(Patch().disc(radius = 1.5f).isX())
    }

    @ParameterizedTest
    @ValueSource(floats = [2f, 3f])
    fun `arrows are not an x`(stroke: Float) {
        // Right arrow: a shaft and a head.
        val right = Patch(40, 40)
        right.line(6f, 20f, 33f, 20f, stroke, smooth = true)
        right.line(22f, 9f, 33f, 20f, stroke, smooth = true)
        right.line(22f, 31f, 33f, 20f, stroke, smooth = true)
        assertFalse(right.isX())
        // Back arrow.
        val left = Patch(40, 40)
        left.line(6f, 20f, 33f, 20f, stroke, smooth = true)
        left.line(17f, 9f, 6f, 20f, stroke, smooth = true)
        left.line(17f, 31f, 6f, 20f, stroke, smooth = true)
        assertFalse(left.isX())
    }

    @ParameterizedTest
    @ValueSource(floats = [2f, 3f])
    fun `skip chevrons are not an x`(stroke: Float) {
        val single = Patch(40, 40)
        single.line(12f, 6f, 28f, 20f, stroke, smooth = true)
        single.line(28f, 20f, 12f, 34f, stroke, smooth = true)
        assertFalse(single.isX())
        val double = Patch(40, 40)
        double.line(6f, 8f, 18f, 20f, stroke, smooth = true)
        double.line(18f, 20f, 6f, 32f, stroke, smooth = true)
        double.line(20f, 8f, 32f, 20f, stroke, smooth = true)
        double.line(32f, 20f, 20f, 32f, stroke, smooth = true)
        assertFalse(double.isX())
    }

    @Test
    fun `a play triangle and a menu icon are not an x`() {
        val play = Patch(40, 40)
        play.line(12f, 8f, 12f, 32f, smooth = true)
        play.line(12f, 8f, 32f, 20f, smooth = true)
        play.line(12f, 32f, 32f, 20f, smooth = true)
        assertFalse(play.isX())
        val menu = Patch(40, 40)
        for (y in listOf(10f, 20f, 30f)) menu.line(8f, y, 32f, y, smooth = true)
        assertFalse(menu.isX())
    }

    /** "Skip ›" in the corner of an ad, drawn as strokes: no letter and no chevron is an X. */
    @Test
    fun `skip text with a chevron is not an x`() {
        val area = Patch(120, 60, background = 30)
        // S
        area.line(24f, 18f, 12f, 18f, 2.5f, smooth = true)
        area.line(12f, 18f, 12f, 29f, 2.5f, smooth = true)
        area.line(12f, 29f, 24f, 29f, 2.5f, smooth = true)
        area.line(24f, 29f, 24f, 40f, 2.5f, smooth = true)
        area.line(24f, 40f, 12f, 40f, 2.5f, smooth = true)
        // k
        area.line(32f, 16f, 32f, 40f, 2.5f, smooth = true)
        area.line(32f, 32f, 42f, 24f, 2.5f, smooth = true)
        area.line(34f, 31f, 43f, 40f, 2.5f, smooth = true)
        // i
        area.line(50f, 25f, 50f, 40f, 2.5f, smooth = true)
        area.disc(1.5f, cx = 50f, cy = 19f, smooth = true)
        // p
        area.line(58f, 25f, 58f, 48f, 2.5f, smooth = true)
        area.ring(6f, 2.5f, cx = 64f, cy = 31f, smooth = true)
        // ›
        area.line(80f, 22f, 90f, 30f, 2.5f, smooth = true)
        area.line(90f, 30f, 80f, 38f, 2.5f, smooth = true)
        assertFalse(area.find().found())
    }

    /** Item 27: a corner of an ad, searched as the shield does it: the X sits on a circle over a photo. */
    @ParameterizedTest
    @ValueSource(ints = [1, 2, 3])
    fun `the search finds a close button in a corner of a photo ad`(seed: Int) {
        val area = Patch(120, 120).photo(seed, low = 60, high = 230).shade(radius = 17f, alpha = 0.55f, cx = 96f, cy = 26f)
        area.x(89f, 19f, 103f, 33f, stroke = 2.4f, value = 252, smooth = true)
        val match = area.find()
        assertNotNull(match)
        assertTrue(match!!.found, "score ${match.score}")
        assertTrue(abs(match.left - 89) <= 2 && abs(match.top - 19) <= 2, "at ${match.left},${match.top}")
        assertTrue(abs(match.width - 15) <= 3 && abs(match.height - 15) <= 3, "size ${match.width}x${match.height}")
    }

    @Test
    fun `the search reports the best near miss when there is no x`() {
        val area = Patch(60, 60, background = 30)
        area.line(30f, 12f, 30f, 48f)
        area.line(12f, 30f, 48f, 30f)
        val match = area.find()
        assertNotNull(match)
        assertFalse(match!!.found)
        assertEquals(Patch(60, 60, background = 128).find(), null)
    }

    @Test
    fun `bad patch sizes are rejected`() {
        assertThrows<IllegalArgumentException> { XShapeDetector.isXShape(IntArray(16), 4, 4) }
        assertThrows<IllegalArgumentException> { XShapeDetector.isXShape(IntArray(10), 32, 32) }
        assertThrows<IllegalArgumentException> { XShapeDetector.find(IntArray(32 * 32), 32, 32, intArrayOf(), 6, 30) }
    }

    private fun XMatch?.found() = this?.found == true
}
