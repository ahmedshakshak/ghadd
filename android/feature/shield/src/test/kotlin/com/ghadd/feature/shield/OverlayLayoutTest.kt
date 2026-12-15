package com.ghadd.feature.shield

import com.ghadd.core.detection.PixelFrame
import com.ghadd.core.model.BoundingBox
import com.ghadd.core.model.ShieldMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OverlayLayoutTest {
    private val screen = BoundingBox(0f, 0f, 1080f, 2400f)

    @Test
    fun `patches grow by the margin and stay on screen`() {
        assertEquals(BoundingBox(88f, 176f, 312f, 624f), OverlayLayout.patchRect(BoundingBox(100f, 200f, 300f, 600f), screen))
        assertEquals(BoundingBox(0f, 0f, 106f, 106f), OverlayLayout.patchRect(BoundingBox(0f, 0f, 100f, 100f), screen))
        assertNull(OverlayLayout.patchRect(BoundingBox(2000f, 0f, 2100f, 100f), screen))
    }

    @Test
    fun `cutouts grow a little around the button`() {
        assertEquals(BoundingBox(968f, 28f, 1072f, 132f), OverlayLayout.cutoutRect(BoundingBox(980f, 40f, 1060f, 120f), screen))
    }

    @Test
    fun `uncovered edges are a band of the shorter side`() {
        val band = 1080f * OverlayLayout.EDGE_BAND
        assertEquals(BoundingBox(band, band, 1080f - band, 2400f - band), OverlayLayout.edgesUncovered(screen))
    }

    @Test
    fun `shift moves both corners`() {
        assertEquals(BoundingBox(110f, 150f, 210f, 250f), OverlayLayout.shifted(BoundingBox(100f, 200f, 200f, 300f), 10f, -50f))
    }

    @Test
    fun `countdown rounds up to whole seconds`() {
        assertEquals(30, OverlayLayout.countdownSeconds(29_001))
        assertEquals(1, OverlayLayout.countdownSeconds(1))
        assertEquals(0, OverlayLayout.countdownSeconds(0))
    }

    @Test
    fun `blur mode blurs, the strict modes cover`() {
        assertEquals(HideStyle.BLUR, HideStyle.forMode(ShieldMode.BLUR))
        assertEquals(HideStyle.COVER, HideStyle.forMode(ShieldMode.SMART_STRICT))
        assertEquals(HideStyle.COVER, HideStyle.forMode(ShieldMode.STRICT_EVERYWHERE))
    }

    @Test
    fun `pixelate averages blocks in frame coordinates`() {
        val frame = PixelFrame()
        // 60x120 frame at half scale: it shows a 120x240 screen area starting at (100, 0).
        frame.reset(60, 120, screenLeft = 100f, screenTop = 0f, screenScale = 2f)
        for (y in 0 until 120) for (x in 0 until 60) frame.pixels[y * 60 + x] = if (y < 60) 0xFF_FF_00_00.toInt() else 0xFF_00_00_FF.toInt()
        val patch = Pixelator.pixelate(frame, BoundingBox(100f, 0f, 220f, 240f))!!
        assertEquals(3, patch.columns)
        assertEquals(6, patch.rows)
        assertEquals(0xFF_FF_00_00.toInt(), patch.pixels[0])
        assertEquals(0xFF_00_00_FF.toInt(), patch.pixels[patch.pixels.size - 1])
    }

    @Test
    fun `pixelate ignores boxes outside the frame`() {
        val frame = PixelFrame()
        frame.reset(10, 10)
        assertNull(Pixelator.pixelate(frame, BoundingBox(50f, 50f, 60f, 60f)))
    }
}
