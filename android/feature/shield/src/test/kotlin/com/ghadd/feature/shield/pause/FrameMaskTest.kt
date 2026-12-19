package com.ghadd.feature.shield.pause

import com.ghadd.core.detection.PixelFrame
import com.ghadd.core.model.BoundingBox
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

/** Decision 0058: on Android 11 to 13 the pause button is painted out of display screenshots. */
class FrameMaskTest {
    private val page = 0xFF204060.toInt()
    private val button = 0xFFEBC248.toInt()

    private fun frame(
        width: Int,
        height: Int,
        scale: Float = 1f,
    ): PixelFrame =
        PixelFrame().apply {
            reset(width, height, screenScale = scale, includesOverlay = true)
            pixels.fill(page, 0, width * height)
        }

    private fun PixelFrame.paint(
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        color: Int,
    ) {
        for (y in top until bottom) for (x in left until right) pixels[y * width + x] = color
    }

    @Test
    fun `the button's pixels become the colour around it`() {
        val frame = frame(40, 40)
        frame.paint(10, 10, 20, 20, button)
        FrameMask.paintOut(frame, listOf(BoundingBox(10f, 10f, 20f, 20f)))
        for (i in 0 until 40 * 40) assertEquals(page, frame.pixels[i])
    }

    @Test
    fun `both looks of the button give the same frame`() {
        val quiet = frame(40, 40).apply { paint(10, 10, 20, 20, 0xFF8090A0.toInt()) }
        val paused = frame(40, 40).apply { paint(10, 10, 20, 20, button) }
        val box = listOf(BoundingBox(10f, 10f, 20f, 20f))
        FrameMask.paintOut(quiet, box)
        FrameMask.paintOut(paused, box)
        assertArrayEquals(quiet.pixels.copyOf(1600), paused.pixels.copyOf(1600))
    }

    @Test
    fun `pixels away from the box stay as they were`() {
        val frame = frame(40, 40)
        val person = 0xFFAA5522.toInt()
        frame.paint(25, 5, 35, 35, person)
        frame.paint(10, 10, 20, 20, button)
        FrameMask.paintOut(frame, listOf(BoundingBox(10f, 10f, 20f, 20f)))
        for (y in 5 until 35) for (x in 25 until 35) assertEquals(person, frame.pixels[y * 40 + x])
        assertEquals(page, frame.pixels[15 * 40 + 15])
    }

    @Test
    fun `screen boxes are mapped into a scaled frame, one pixel wider`() {
        // One frame pixel is 24 screen pixels.
        val frame = frame(46, 100, scale = 24f)
        // Screen box 240..480 by 480..720 is frame 10..20 by 20..30; the mask also takes 9 and 20, 19 and 30.
        frame.paint(9, 19, 21, 31, button)
        FrameMask.paintOut(frame, listOf(BoundingBox(240f, 480f, 480f, 720f)))
        for (i in 0 until 46 * 100) assertEquals(page, frame.pixels[i])
    }

    @Test
    fun `a box off the frame or cut by its edge is safe`() {
        val frame = frame(20, 20)
        frame.paint(0, 0, 5, 5, button)
        FrameMask.paintOut(
            frame,
            listOf(BoundingBox(-10f, -10f, 5f, 5f), BoundingBox(100f, 100f, 200f, 200f), BoundingBox(-50f, -50f, -40f, -40f)),
        )
        for (i in 0 until 400) assertEquals(page, frame.pixels[i])
        // A box over the whole frame has no pixels around it: mid grey.
        FrameMask.paintOut(frame, listOf(BoundingBox(0f, 0f, 20f, 20f)))
        assertEquals(0xFF808080.toInt(), frame.pixels[0])
        assertEquals(0xFF808080.toInt(), frame.pixels[399])
    }

    @Test
    fun `no boxes change nothing`() {
        val frame = frame(10, 10)
        frame.paint(2, 2, 6, 6, button)
        val before = frame.pixels.copyOf()
        FrameMask.paintOut(frame, emptyList())
        assertArrayEquals(before, frame.pixels)
    }
}
