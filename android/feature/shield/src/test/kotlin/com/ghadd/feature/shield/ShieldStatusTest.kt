package com.ghadd.feature.shield

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

class ShieldStatusTest {
    @After
    fun tearDown() = ShieldStatus.resume()

    @Test
    fun `a timed pause ends when its time is up`() {
        ShieldStatus.pause(15.minutes, nowMillis = 1_000L)
        assertEquals(ShieldPause(1_000L + 15 * 60_000L), ShieldStatus.pause.value)
        ShieldStatus.expirePause(1_000L + 15 * 60_000L - 1)
        assertEquals(1_000L + 15 * 60_000L, ShieldStatus.pause.value?.untilMillis)
        ShieldStatus.expirePause(1_000L + 15 * 60_000L)
        assertNull(ShieldStatus.pause.value)
    }

    @Test
    fun `a pause until resumed never expires`() {
        ShieldStatus.pause(null, nowMillis = 1_000L)
        ShieldStatus.expirePause(Long.MAX_VALUE)
        assertEquals(ShieldPause(null), ShieldStatus.pause.value)
        ShieldStatus.resume()
        assertNull(ShieldStatus.pause.value)
    }

    @Test
    fun `pausing again replaces the end time`() {
        ShieldStatus.pause(15.minutes, nowMillis = 0L)
        ShieldStatus.pause(1.hours, nowMillis = 60_000L)
        assertEquals(60_000L + 3_600_000L, ShieldStatus.pause.value?.untilMillis)
    }

    @Test
    fun `isOver compares with the end time`() {
        assertFalse(ShieldPause(10L).isOver(9L))
        assertTrue(ShieldPause(10L).isOver(10L))
        assertFalse(ShieldPause(null).isOver(Long.MAX_VALUE))
    }
}
