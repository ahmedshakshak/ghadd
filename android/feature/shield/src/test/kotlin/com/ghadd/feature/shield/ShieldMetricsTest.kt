package com.ghadd.feature.shield

import com.ghadd.core.detection.Detection
import com.ghadd.core.detection.PixelFrame
import com.ghadd.core.detection.fake.FakeGenderClassifier
import com.ghadd.core.detection.fake.FakePersonDetector
import com.ghadd.core.model.BoundingBox
import com.ghadd.core.model.GenderTarget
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

    @Test
    fun `stages have no budget and never warn`() {
        val warnings = ArrayList<String>()
        val metrics = ShieldMetrics(windowSize = 100) { warnings.add(it) }
        repeat(ShieldMetrics.CHECK_EVERY.toInt()) { metrics.record(ShieldMetric.STAGE_DETECTOR, 5_000) }
        assertTrue(warnings.isEmpty())
        val detector = metrics.summary().single { it.metric == ShieldMetric.STAGE_DETECTOR }
        assertTrue(detector.metric.isStage)
        assertEquals(5_000L, detector.p95Millis)
        assertFalse(detector.overBudget)
        assertFalse(ShieldMetric.COVER_AFTER_CHECK.isStage)
    }

    @Test
    fun `a model run records its stages, one classifier sample per crop`() {
        val metrics = ShieldMetrics()
        val analyzer =
            FrameAnalyzer(
                FakePersonDetector(
                    listOf(
                        Detection(BoundingBox(10f, 10f, 100f, 300f), 0.9f),
                        Detection(BoundingBox(300f, 10f, 400f, 300f), 0.9f),
                    ),
                ),
                FakeGenderClassifier(),
            )
        val frame = PixelFrame().apply { reset(540, 1200, screenScale = 2f) }
        val analysis =
            analyzer.analyze(
                frame,
                AnalysisRequest(GenderTarget.WOMEN, hideAllPeople = false, style = HideStyle.COVER, epoch = 1),
            )
        assertEquals(2, analysis.times.classifierNanos.size)
        assertTrue(analysis.times.finishedAtNanos > 0L)
    }
}
