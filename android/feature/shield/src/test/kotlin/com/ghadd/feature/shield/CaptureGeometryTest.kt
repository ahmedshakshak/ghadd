package com.ghadd.feature.shield

import com.ghadd.core.detection.PixelFrame
import com.ghadd.core.model.BoundingBox
import org.junit.Assert.assertEquals
import org.junit.Test

/** Numbers from the emulator report: Pixel 7 emulator, 1080 x 2400, status bar 0 to 136 px. */
class CaptureGeometryTest {
    private val screen = BoundingBox(0f, 0f, 1080f, 2400f)

    @Test
    fun `Chrome below the status bar starts at its bounds`() {
        // Window bounds (0, 136, 1080, 2400); the window screenshot is 1080 x 2264.
        val origin = CaptureGeometry.windowOrigin(1080, 2264, BoundingBox(0f, 136f, 1080f, 2400f), screen)
        assertEquals(0f to 136f, origin)
    }

    @Test
    fun `a full-screen window under the status bar starts at the top`() {
        // Edge to edge: the window is 1080 x 2400, but the status bar (0 to 136) and the gesture
        // bar (2337 to 2400) take touches, so Android reports smaller bounds.
        val origin = CaptureGeometry.windowOrigin(1080, 2400, BoundingBox(0f, 136f, 1080f, 2337f), screen)
        assertEquals(0f to 0f, origin)
    }

    @Test
    fun `stale bounds from an opening animation are moved onto the screen (bug E)`() {
        // The report's 9 px shift: bounds kept from the first frame of Chrome's opening animation.
        val origin = CaptureGeometry.windowOrigin(1080, 2264, BoundingBox(9f, 136f, 1089f, 2400f), screen)
        assertEquals(0f to 136f, origin)
    }

    @Test
    fun `a dialog keeps its own place`() {
        val dialog = BoundingBox(90f, 700f, 990f, 1500f)
        assertEquals(90f to 700f, CaptureGeometry.windowOrigin(900, 800, dialog, screen))
    }

    @Test
    fun `a box in the screenshot maps to the same place on the screen`() {
        // The photo's top edge is 1221 px down the screen, 1085 px down Chrome's window.
        val (left, top) = CaptureGeometry.windowOrigin(1080, 2264, BoundingBox(0f, 136f, 1080f, 2400f), screen)
        // FrameReader scales 1080 x 2264 to 488 x 1024; the long side sets the scale.
        val scale = 2264f / 1024f
        val frame = PixelFrame().apply { reset(488, 1024, left, top, scale) }
        assertEquals(1221f, frame.toScreenY(1085f / scale), 0.5f)
        assertEquals(213f, frame.toScreenX(213f / scale), 0.5f)
        // The bottom row of the frame is the bottom of the screen.
        assertEquals(2400f, frame.toScreenY(1024f), 0.5f)
    }
}
