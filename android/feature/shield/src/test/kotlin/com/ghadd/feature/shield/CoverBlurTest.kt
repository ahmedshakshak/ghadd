package com.ghadd.feature.shield

import com.ghadd.core.detection.PixelFrame
import com.ghadd.core.model.BlurStrength
import com.ghadd.core.model.BoundingBox
import com.ghadd.core.model.CoverLook
import com.ghadd.core.policy.HideRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Decision 0061: the blur of blurred covers. */
class CoverBlurTest {
    private val red = 0xFF_FF_00_00.toInt()
    private val blue = 0xFF_00_00_FF.toInt()

    /** A frame like the phone's: 1080 x 2400 screen read at 461 x 1024. */
    private fun phoneFrame(): PixelFrame =
        PixelFrame().apply {
            reset(461, 1024, screenScale = 2400f / 1024f)
            for (i in 0 until width * height) pixels[i] = if ((i % width) / 20 % 2 == 0) red else blue
        }

    @Test
    fun `a solid look covers, a blurred look blurs`() {
        assertEquals(HideStyle.BLUR, HideStyle.of(CoverLook.BLURRED))
        assertEquals(HideStyle.COVER, HideStyle.of(CoverLook.SOLID))
    }

    @Test
    fun `the strength gives the cell size in screen pixels`() {
        assertEquals(BlurSpec(20f * 2.625f, BlurStrength.PASSES), BlurSpec.of(BlurStrength.MIN, 2.625f))
        assertEquals(BlurSpec(72f * 2.625f, BlurStrength.PASSES), BlurSpec.of(BlurStrength.MAX, 2.625f))
        assertEquals(BlurSpec(46f * 0.5f, BlurStrength.PASSES), BlurSpec.of(BlurStrength.DEFAULT, 0f))
    }

    @Test
    fun `the output has one pixel per cell, placed where it was cut, in frame coordinates`() {
        val frame = PixelFrame()
        // 60 x 120 frame at half scale: it shows a 120 x 240 screen area from (100, 0).
        frame.reset(60, 120, screenLeft = 100f, screenTop = 0f, screenScale = 2f)
        for (y in 0 until 120) for (x in 0 until 60) frame.pixels[y * 60 + x] = if (y < 60) red else blue
        val blur = CoverBlur.blur(frame, BoundingBox(100f, 0f, 220f, 240f), BlurSpec(cellPx = 40f, passes = 0))!!
        assertEquals(3, blur.image.columns)
        assertEquals(6, blur.image.rows)
        assertEquals(red, blur.image.pixels[0])
        assertEquals(blue, blur.image.pixels.last())
        assertEquals(BoundingBox(100f, 0f, 220f, 240f), blur.rect)
        // A box reaching off the frame is cut to it.
        assertEquals(BoundingBox(100f, 0f, 220f, 240f), CoverBlur.blur(frame, BoundingBox(0f, -50f, 400f, 300f), BlurSpec(40f, 0))!!.rect)
    }

    @Test
    fun `boxes outside the frame give nothing`() {
        val frame = PixelFrame()
        frame.reset(10, 10)
        assertNull(CoverBlur.blur(frame, BoundingBox(50f, 50f, 60f, 60f), BlurSpec(8f, 2)))
    }

    @Test
    fun `smoothing keeps a flat colour and softens an edge`() {
        val flat = IntArray(100 * 100) { red }
        val patch = CoverBlur.shrink(flat, 100, 100, 0f, 0f, 100f, 100f, cell = 10f, passes = 2)!!
        assertTrue(patch.pixels.all { it == red })
        val edge = IntArray(100 * 100) { if (it % 100 < 50) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
        val sharp = CoverBlur.shrink(edge, 100, 100, 0f, 0f, 100f, 100f, cell = 10f, passes = 0)!!
        val soft = CoverBlur.shrink(edge, 100, 100, 0f, 0f, 100f, 100f, cell = 10f, passes = 2)!!
        // The cell just left of the edge was black; smoothing lets the white in.
        assertEquals(0, sharp.pixels[4] and 0xFF)
        assertTrue(soft.pixels[4] and 0xFF in 40..215)
    }

    @Test
    fun `a whole screen gives a small picture, no full-size copy`() {
        val frame = phoneFrame()
        for (strength in listOf(BlurStrength.MIN, BlurStrength.DEFAULT, BlurStrength.MAX)) {
            val blur = CoverBlur.screen(frame, BlurSpec.of(strength, 2.625f))!!
            assertEquals(frame.screenBounds, blur.rect)
            assertTrue(blur.image.pixels.size <= CoverBlur.MAX_CELLS * CoverBlur.MAX_CELLS)
        }
        // The weakest stop on this phone: cells of 52.5 screen pixels, so 21 x 46.
        val weakest = CoverBlur.screen(frame, BlurSpec.of(BlurStrength.MIN, 2.625f))!!.image
        assertEquals(21, weakest.columns)
        assertEquals(46, weakest.rows)
    }

    @Test
    fun `tiny cells are capped, so the cost stays bounded`() {
        val frame = phoneFrame()
        val blur = CoverBlur.screen(frame, BlurSpec(cellPx = 1f, passes = 2))!!
        assertEquals(CoverBlur.MAX_CELLS, blur.image.columns)
        assertEquals(CoverBlur.MAX_CELLS, blur.image.rows)
        // At most MAX_CELLS² cells of SAMPLES² reads each, however big the frame. Warm up, then time it.
        repeat(20) { CoverBlur.screen(frame, BlurSpec(cellPx = 1f, passes = 2)) }
        val start = System.nanoTime()
        repeat(RUNS) { CoverBlur.screen(frame, BlurSpec(cellPx = 1f, passes = 2)) }
        val millis = (System.nanoTime() - start) / 1e6 / RUNS
        assertTrue("$millis ms per blur", millis < 20.0)
    }

    @Test
    fun `a person keeps the blur from before the cover when the frame shows it`() {
        val image = BlurPatch(1, 1, intArrayOf(red))
        val old = Patch(1, BoundingBox(0f, 0f, 100f, 200f), PlacedBlur(image, BoundingBox(-10f, -20f, 110f, 220f)))
        val held = hidden(BoundingBox(5f, 10f, 105f, 210f), blur = null)
        val kept = PersonBlur.next(held, held.box, old, blurred = true)!!
        assertSame(image, kept.image)
        assertEquals("it moves with the box", BoundingBox(-5f, -10f, 115f, 230f), kept.rect)
        // A fresh blur wins, and moves with the content.
        val fresh = PlacedBlur(BlurPatch(1, 1, intArrayOf(blue)), BoundingBox(0f, 0f, 100f, 200f))
        val seen = hidden(BoundingBox(0f, 0f, 100f, 200f), fresh)
        assertEquals(BoundingBox(0f, 30f, 100f, 230f), PersonBlur.next(seen, BoundingBox(0f, 30f, 100f, 230f), old, blurred = true)!!.rect)
        // A new person with no blur yet is solid. Solid covers never carry a blur.
        assertNull(PersonBlur.next(held, held.box, previous = null, blurred = true))
        assertNull(PersonBlur.next(seen, seen.box, old, blurred = false))
    }

    @Test
    fun `a moved cover moves its blur`() {
        val patch = Patch(1, BoundingBox(0f, 0f, 10f, 10f), PlacedBlur(BlurPatch(1, 1, intArrayOf(red)), BoundingBox(-1f, -1f, 11f, 11f)))
        val moved = patch.moved(5f, -3f)
        assertEquals(BoundingBox(5f, -3f, 15f, 7f), moved.box)
        assertEquals(BoundingBox(4f, -4f, 16f, 8f), moved.blur!!.rect)
    }

    private fun hidden(
        box: BoundingBox,
        blur: PlacedBlur?,
    ) = HiddenPerson(1, box, held = blur == null, blur = blur, rule = HideRule.CHECKING, settled = true)

    private companion object {
        const val RUNS = 50
    }
}
