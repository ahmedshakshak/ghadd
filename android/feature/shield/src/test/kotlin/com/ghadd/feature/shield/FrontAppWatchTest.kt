package com.ghadd.feature.shield

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Item 25: the shield never stops without a word. */
class FrontAppWatchTest {
    @Test
    fun `events with no capture for 3 s ask for a heal, once`() {
        val watch = StallWatch()
        assertFalse(watch.onEvent(10_000))
        assertFalse(watch.onEvent(12_999))
        assertTrue(watch.onEvent(13_000))
        // The wait starts again after a heal.
        assertFalse(watch.onEvent(13_100))
        assertFalse(watch.onEvent(16_099))
        assertTrue(watch.onEvent(16_100))
    }

    @Test
    fun `a capture or a state change starts the wait again`() {
        val watch = StallWatch(healAfterMillis = 3_000)
        watch.onEvent(0)
        watch.onCaptureStarted()
        assertFalse(watch.onEvent(2_900))
        assertFalse(watch.onEvent(5_000))
        watch.reset()
        assertFalse(watch.onEvent(6_000))
        assertTrue(watch.onEvent(9_000))
    }

    @Test
    fun `the front app is read again after 0_2 s, doubling to at most 5 s`() {
        assertEquals(listOf(200L, 400L, 800L, 1_600L, 3_200L, 5_000L, 5_000L), (0..6).map(SeedBackoff::delayMillis))
        assertEquals(5_000L, SeedBackoff.delayMillis(1_000))
    }
}
