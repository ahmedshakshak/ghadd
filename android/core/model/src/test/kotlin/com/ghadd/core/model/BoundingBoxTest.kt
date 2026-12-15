package com.ghadd.core.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class BoundingBoxTest {
    private val box = BoundingBox(0f, 0f, 10f, 10f)

    @Test
    fun `iou of identical boxes is 1`() {
        assertEquals(1f, box.iou(box))
    }

    @Test
    fun `iou of disjoint boxes is 0`() {
        assertEquals(0f, box.iou(BoundingBox(20f, 20f, 30f, 30f)))
    }

    @Test
    fun `iou of touching boxes is 0`() {
        assertEquals(0f, box.iou(BoundingBox(10f, 0f, 20f, 10f)))
    }

    @Test
    fun `iou of half overlap`() {
        val other = BoundingBox(5f, 0f, 15f, 10f)
        assertEquals(50f / 150f, box.iou(other), 1e-6f)
    }

    @Test
    fun `inverted box is rejected`() {
        assertThrows<IllegalArgumentException> { BoundingBox(10f, 0f, 0f, 10f) }
    }
}
