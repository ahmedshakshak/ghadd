package com.ghadd.feature.shield.report

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Decision 0046 (amended 2026-12-18): skip reasons over the last minute, for `report.json`. */
class SkipCountsTest {
    @Test
    fun `counts each reason over the last minute, highest first`() {
        val counts = SkipCounts()
        repeat(3) { counts.add(SkipReason.PAUSED, 10_000L + it) }
        counts.add(SkipReason.RATE_LIMIT, 20_000)
        repeat(5) { counts.add(SkipReason.CAPTURE_IN_FLIGHT, 30_000) }
        val seen = counts.counts(30_500)
        assertEquals(mapOf("capture_in_flight" to 5, "paused" to 3, "rate_limit" to 1), seen)
        assertEquals(listOf("capture_in_flight", "paused", "rate_limit"), seen.keys.toList())
    }

    @Test
    fun `counts older than a minute drop out`() {
        val counts = SkipCounts()
        counts.add(SkipReason.SCREEN_OFF, 0)
        counts.add(SkipReason.PAUSED, 59_000)
        assertEquals(mapOf("screen_off" to 1, "paused" to 1), counts.counts(59_999))
        assertEquals(mapOf("paused" to 1), counts.counts(60_000))
        assertTrue(counts.counts(200_000).isEmpty())
    }

    @Test
    fun `memory stays fixed however long events come`() {
        val counts = SkipCounts()
        // Ten minutes of 20 events a second: each slot is reused, and only the last minute counts.
        for (second in 0 until 600) repeat(20) { counts.add(SkipReason.NOT_FRONT_APP, second * 1_000L + it) }
        assertEquals(mapOf("not_front_app" to 60 * 20), counts.counts(599_999))
    }

    @Test
    fun `nothing seen is an empty map`() {
        assertTrue(SkipCounts().counts(1_000).isEmpty())
    }
}
