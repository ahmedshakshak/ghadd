package com.ghadd.feature.shield

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShieldMetricsTest {
    @Test
    fun `percentiles use the nearest rank of the newest samples`() {
        val window = RollingPercentiles(capacity = 100)
        assertNull(window.percentile(0.5))
        (1..100L).shuffled().forEach(window::add)
        assertEquals(50L, window.percentile(0.5))
        assertEquals(95L, window.percentile(0.95))
        assertEquals(1L, window.percentile(0.0))
        assertEquals(100L, window.percentile(1.0))
    }

    @Test
    fun `old samples roll out of the window`() {
        val window = RollingPercentiles(capacity = 4)
        listOf(900L, 900L, 900L, 900L, 10L, 20L, 30L, 40L).forEach(window::add)
        assertEquals(4, window.size)
        assertEquals(8L, window.total)
        assertEquals(40L, window.percentile(0.95))
    }

    @Test
    fun `a p95 over budget warns once per check interval`() {
        val warnings = ArrayList<String>()
        val metrics = ShieldMetrics(windowSize = 100) { warnings.add(it) }
        repeat(ShieldMetrics.CHECK_EVERY.toInt() - 1) { metrics.record(ShieldMetric.COVER_AFTER_CHECK, 900) }
        assertTrue(warnings.isEmpty())
        metrics.record(ShieldMetric.COVER_AFTER_CHECK, 900)
        assertEquals(1, warnings.size)
        assertTrue(warnings.single().contains("COVER_AFTER_CHECK p95 is 900 ms"))
        repeat(ShieldMetrics.CHECK_EVERY.toInt()) { metrics.record(ShieldMetric.CAPTURE_TO_RESULT, 10) }
        assertEquals(1, warnings.size)
    }

    @Test
    fun `the summary reports every metric and its budget`() {
        val metrics = ShieldMetrics()
        metrics.record(ShieldMetric.COVER_FIRST, 8)
        metrics.record(ShieldMetric.COVER_FIRST, 150)
        val summary = metrics.summary()
        assertEquals(ShieldMetric.entries, summary.map { it.metric })
        val first = summary.first()
        assertEquals(2L, first.count)
        assertEquals(8L, first.p50Millis)
        assertEquals(150L, first.p95Millis)
        assertTrue(first.overBudget)
        assertFalse(summary.last().overBudget)
        metrics.clear()
        assertEquals(0L, metrics.summary().first().count)
    }
}
