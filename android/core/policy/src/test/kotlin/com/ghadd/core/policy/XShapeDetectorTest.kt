package com.ghadd.core.policy

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.random.Random

class XShapeDetectorTest {
    /** A synthetic grayscale patch. Shapes are drawn by distance, so strokes have a real width. */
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
        ) = paint(value) { x, y -> distanceToSegment(x, y, x0, y0, x1, y1) <= stroke / 2 }

        fun ring(
            radius: Float,
            stroke: Float = 2f,
            value: Int = 235,
        ) = paint(value) { x, y -> abs(hypot(x - centreX, y - centreY) - radius) <= stroke / 2 }

        fun disc(
            radius: Float,
            value: Int = 235,
        ) = paint(value) { x, y -> hypot(x - centreX, y - centreY) <= radius }

        fun x(
            inset: Float = 4f,
            stroke: Float = 3f,
            value: Int = 235,
        ): Patch {
            line(inset, inset, width - 1 - inset, height - 1 - inset, stroke, value)
            line(width - 1 - inset, inset, inset, height - 1 - inset, stroke, value)
            return this
        }

        fun isX() = XShapeDetector.isXShape(pixels, width, height)

        private val centreX get() = (width - 1) / 2f
        private val centreY get() = (height - 1) / 2f

        private fun paint(
            value: Int,
            inside: (Float, Float) -> Boolean,
        ): Patch {
            for (y in 0 until height) for (x in 0 until width) if (inside(x.toFloat(), y.toFloat())) pixels[y * width + x] = value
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

    @Test
    fun `plus is not an x`() {
        val patch = Patch()
        patch.line(15.5f, 4f, 15.5f, 27f)
        patch.line(4f, 15.5f, 27f, 15.5f)
        assertFalse(patch.isX())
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

    @Test
    fun `bad patch sizes are rejected`() {
        assertThrows<IllegalArgumentException> { XShapeDetector.isXShape(IntArray(16), 4, 4) }
        assertThrows<IllegalArgumentException> { XShapeDetector.isXShape(IntArray(10), 32, 32) }
    }
}
