package com.ghadd.feature.shield

import com.ghadd.core.detection.PixelFrame
import com.ghadd.core.model.BoundingBox
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Item 24, layer 3: the scroll between two captures, measured on the frames alone. */
class ImageShiftTest {
    private val frameWidth = 480
    private val frameHeight = 1000
    private val bar = 80

    /** Screen pixels per frame pixel, as on a 1080 px wide phone. */
    private val scale = 2.25f
    private val feed = SyntheticFeed(frameWidth, 6_000, seed = 11)

    /** The scrolling list below the top bar, in screen pixels. */
    private val list = BoundingBox(0f, bar * scale, frameWidth * scale, frameHeight * scale)

    private fun frame(
        paint: (PixelFrame) -> Unit,
        overlay: Boolean = false,
    ): PixelFrame =
        PixelFrame().apply {
            reset(frameWidth, frameHeight, screenScale = scale, includesOverlay = overlay)
            paint(this)
        }

    private fun shift(
        before: (PixelFrame) -> Unit,
        after: (PixelFrame) -> Unit,
        region: BoundingBox = list,
    ): ImageShift? {
        val memory = FrameMemory()
        memory.matchesLast(frame(before))
        memory.matchesLast(frame(after))
        return memory.shift(region)
    }

    @Test
    fun `content scrolled up is measured to the pixel, below a top bar that stays`() {
        for (rows in listOf(13, 137, 402)) {
            val s = shift({ feed.paint(it, 500, bar) }, { feed.paint(it, 500 + rows, bar) })!!
            assertTrue("$rows rows: $s", s.confident)
            assertEquals("$rows rows", -rows * scale, s.dy, scale)
            assertEquals(0f, s.dx, scale)
        }
    }

    @Test
    fun `content scrolled down is measured too`() {
        val s = shift({ feed.paint(it, 900, bar) }, { feed.paint(it, 780, bar) })!!
        assertTrue(s.confident)
        assertEquals(120 * scale, s.dy, scale)
    }

    @Test
    fun `a carousel moved sideways is measured in its own band`() {
        val band = BoundingBox(0f, 300 * scale, frameWidth * scale, 600 * scale)
        val s = shift({ feed.paint(it, 2_000, 0, shiftX = 0) }, { feed.paint(it, 2_000, 0, shiftX = -60) }, band)!!
        assertTrue(s.confident)
        assertEquals(0f, s.dy, scale)
        assertEquals(-60 * scale, s.dx, scale)
    }

    @Test
    fun `the same frame twice did not move`() {
        val memory = FrameMemory()
        memory.matchesLast(frame({ feed.paint(it, 500, bar) }))
        memory.matchesLast(frame({ feed.paint(it, 500, bar) }))
        assertEquals(ImageShift.NONE, memory.shift(list))
    }

    @Test
    fun `a blank page, a repeating list or new content give no sure shift`() {
        val blank: (PixelFrame) -> Unit = { f -> f.pixels.fill(SyntheticFeed.gray(250), 0, f.width * f.height) }
        val blankShift =
            shift({
                blank(it)
                it.pixels[0] = 1
            }, blank)
        assertTrue("blank: $blankShift", blankShift == null || !blankShift.confident)

        // Equal cards every 100 rows: a move of 40 rows also fits 140 or -60.
        val cards: (Int) -> (PixelFrame) -> Unit = { scroll ->
            { f ->
                for (y in 0 until f.height) {
                    val level = if ((y + scroll) % 100 < 12) 60 else 245
                    f.pixels.fill(SyntheticFeed.gray(level), y * f.width, (y + 1) * f.width)
                }
            }
        }
        val repeated = shift(cards(0), cards(40))!!
        assertFalse("repeating: $repeated", repeated.confident)

        val other = SyntheticFeed(frameWidth, 3_000, seed = 99)
        val changed = shift({ feed.paint(it, 500, bar) }, { other.paint(it, 500, bar) })
        assertTrue("new content: $changed", changed == null || !changed.confident)
    }

    @Test
    fun `frames with our own covers in them, or of another size, are not compared`() {
        val memory = FrameMemory()
        memory.matchesLast(frame({ feed.paint(it, 500, bar) }, overlay = true))
        memory.matchesLast(frame({ feed.paint(it, 600, bar) }, overlay = true))
        assertNull(memory.shift(list))
        val resized = FrameMemory()
        resized.matchesLast(frame({ feed.paint(it, 500, bar) }))
        resized.matchesLast(PixelFrame().apply { reset(frameWidth, frameHeight - 10, screenScale = scale) })
        assertNull(resized.shift(list))
    }

    @Test
    fun `profiles line up with a sub-pixel part`() {
        val prev = FloatArray(300) { kotlin.math.sin(it / 9.0).toFloat() * 40f + it % 17 }
        val cur = FloatArray(300) { i -> prev[(i + 25).coerceAtMost(299)] }
        val a = ShiftEstimator.align(prev, cur, 270, 200)!!
        assertEquals(-25f, a.shift, 0.5f)
        assertTrue(a.confident)
    }
}
