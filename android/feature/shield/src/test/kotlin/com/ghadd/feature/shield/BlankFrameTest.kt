package com.ghadd.feature.shield

import com.ghadd.core.detection.PixelFrame
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Item 23: a loading frame is no proof that an ad is safe. */
class BlankFrameTest {
    private fun frame(
        width: Int = 540,
        height: Int = 1200,
        color: (Int, Int) -> Int,
    ): PixelFrame =
        PixelFrame().apply {
            reset(width, height)
            for (y in 0 until height) for (x in 0 until width) pixels[y * width + x] = color(x, y)
        }

    private fun gray(level: Int): Int = (0xFF shl 24) or (level shl 16) or (level shl 8) or level

    @Test
    fun `black, white and single-colour frames are blank`() {
        assertTrue(BlankFrame.isBlank(frame { _, _ -> gray(0) }))
        assertTrue(BlankFrame.isBlank(frame { _, _ -> gray(255) }))
        assertTrue(BlankFrame.isBlank(frame { _, _ -> 0xFF1565C0.toInt() }))
    }

    @Test
    fun `a loading spinner or a slight gradient is still blank`() {
        val spinner = frame { x, y -> if (x in 250..290 && y in 580..620) gray(200) else gray(10) }
        assertTrue(BlankFrame.isBlank(spinner))
        assertTrue(BlankFrame.isBlank(frame { _, y -> gray(20 + y * 15 / 1200) }))
    }

    @Test
    fun `a frame with content is not blank`() {
        // A photo-like frame: bands of different gray, as people and scenery give.
        assertFalse(BlankFrame.isBlank(frame { x, y -> gray((x / 30 * 37 + y / 40 * 53) % 256) }))
        // A logo on a plain background, taking a fifth of the screen.
        assertFalse(BlankFrame.isBlank(frame { _, y -> if (y in 480..720) gray(230) else gray(15) }))
    }
}
