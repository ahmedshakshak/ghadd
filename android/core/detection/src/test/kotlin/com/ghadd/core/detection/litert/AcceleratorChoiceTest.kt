package com.ghadd.core.detection.litert

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AcceleratorChoiceTest {
    @Test
    fun `the emulator's slow GPU loses to the CPU`() {
        // Measured on the Pixel 7 emulator: detector 234 ms on its GPU path.
        assertFalse(AcceleratorChoice.useGpu(gpuNanos = 234_000_000, cpuNanos = 60_000_000))
    }

    @Test
    fun `a real GPU wins, and keeps near ties`() {
        assertTrue(AcceleratorChoice.useGpu(gpuNanos = 12_000_000, cpuNanos = 45_000_000))
        assertTrue(AcceleratorChoice.useGpu(gpuNanos = 50_000_000, cpuNanos = 45_000_000))
        assertFalse(AcceleratorChoice.useGpu(gpuNanos = 60_000_000, cpuNanos = 45_000_000))
    }

    @Test
    fun `the median ignores one slow run`() {
        assertEquals(40L, AcceleratorChoice.median(longArrayOf(900, 40, 38)))
    }
}
