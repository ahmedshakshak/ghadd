package com.ghadd.core.detection

import com.ghadd.core.model.BoundingBox
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FaceRegionTest {
    @Test
    fun `search region is the top square, or the whole wide box`() {
        assertEquals(BoundingBox(10f, 20f, 30f, 40f), FaceRegion.search(BoundingBox(10f, 20f, 30f, 80f)))
        assertEquals(BoundingBox(0f, 0f, 40f, 20f), FaceRegion.search(BoundingBox(0f, 0f, 40f, 20f)))
    }

    @Test
    fun `bounds round outward and clip to the frame`() {
        val b = PixelBounds().set(100, 50, 10.4f, 5.6f, 20.2f, 49.9f)
        assertEquals(listOf(10, 5, 21, 50), listOf(b.left, b.top, b.right, b.bottom))
        assertTrue(b.inside)
        val clipped = PixelBounds().set(100, 50, -5f, -5f, 120f, 60f)
        assertEquals(listOf(0, 0, 100, 50), listOf(clipped.left, clipped.top, clipped.right, clipped.bottom))
    }

    @Test
    fun `expand grows each side by a share of the box`() {
        // Face 20 x 40 at (40, 40), grown by a quarter: 5 px left and right, 10 px top and bottom.
        val b = PixelBounds().set(200, 200, 40f, 40f, 60f, 80f, expand = 0.25f)
        assertEquals(listOf(35, 30, 65, 90), listOf(b.left, b.top, b.right, b.bottom))
    }

    @Test
    fun `screen boxes map through the frame scale`() {
        val frame = PixelFrame().apply { reset(50, 100, screenLeft = 10f, screenTop = 20f, screenScale = 2f) }
        val b = PixelBounds().setFromScreen(frame, BoundingBox(30f, 40f, 50f, 60f))
        assertEquals(listOf(10, 10, 20, 20), listOf(b.left, b.top, b.right, b.bottom))
    }

    @Test
    fun `a box outside the frame is not inside`() {
        assertFalse(PixelBounds().set(100, 50, 120f, 10f, 140f, 20f).inside)
        assertFalse(PixelBounds().set(100, 50, -40f, 10f, -20f, 20f).inside)
        assertEquals(1, PixelBounds().set(100, 50, 5f, 5f, 5f, 5f).width)
    }
}
