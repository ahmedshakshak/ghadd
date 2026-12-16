package com.ghadd.feature.shield

import android.util.Log
import kotlin.math.ceil

/**
 * What the shield measures (decisions 0035, 0039). The first three have a p95 budget for a
 * mid-range phone. The stages split [CAPTURE_TO_RESULT] and the overlay update; they have no budget.
 */
enum class ShieldMetric(
    val budgetP95Millis: Long?,
) {
    /**
     * From the accessibility event to a cover-first shroud. Risk was already HIGH (Android 14+).
     * Android batches events for up to 50 ms (`notificationTimeout`), so that delay counts too.
     */
    COVER_FIRST(100),

    /**
     * From the accessibility event to a cover that a check asked for: a new person in a frame, or a
     * Sponsored label or Reel in the element tree. Content could show until then.
     */
    COVER_AFTER_CHECK(400),

    /** From the start of a capture to the detection result: screenshot, conversion and models. */
    CAPTURE_TO_RESULT(250),

    /** Stage: Android takes the screenshot. From the request to the buffer in our callback. */
    STAGE_SCREENSHOT(null),

    /** Stage: the screenshot buffer is scaled into the frame the models read. */
    STAGE_FRAME(null),

    /** Stage: the frame is resized and normalized into the detector input. */
    STAGE_PREPROCESS(null),

    /** Stage: the detector model runs and its output is decoded. */
    STAGE_DETECTOR(null),

    /** Stage: the classifier runs on one person crop. One sample per crop. */
    STAGE_CLASSIFIER(null),

    /** Stage: from the detection result to the overlay update on the main thread. */
    STAGE_OVERLAY(null),
    ;

    val isStage: Boolean get() = budgetP95Millis == null
}

/** The newest [capacity] samples of one metric. Not thread-safe. */
class RollingPercentiles(
    private val capacity: Int,
) {
    init {
        require(capacity > 0) { "capacity must be positive" }
    }

    private val samples = LongArray(capacity)
    private var next = 0

    /** Samples in the window. */
    var size: Int = 0
        private set

    /** Samples ever added. */
    var total: Long = 0
        private set

    fun add(value: Long) {
        samples[next] = value
        next = (next + 1) % capacity
        if (size < capacity) size++
        total++
    }

    /** Nearest-rank percentile of the window, [p] in 0..1. Null when empty. */
    fun percentile(p: Double): Long? {
        require(p in 0.0..1.0) { "p must be in 0..1" }
        if (size == 0) return null
        val sorted = samples.copyOf(size).also { it.sort() }
        val rank = ceil(p * size).toInt().coerceIn(1, size)
        return sorted[rank - 1]
    }

    fun clear() {
        next = 0
        size = 0
        total = 0
    }
}

/** p50 and p95 of one metric's window. [count] counts every sample since the shield started. */
data class MetricSummary(
    val metric: ShieldMetric,
    val count: Long,
    val p50Millis: Long?,
    val p95Millis: Long?,
) {
    val overBudget: Boolean
        get() {
            val budget = metric.budgetP95Millis ?: return false
            return p95Millis != null && p95Millis > budget
        }
}

/**
 * Rolling latency percentiles (decision 0035). In memory only: never stored, never sent. Every
 * [CHECK_EVERY] samples of a metric, a p95 over its budget is reported to [warn].
 */
class ShieldMetrics(
    private val windowSize: Int = WINDOW,
    private val warn: (String) -> Unit = {},
) {
    private val windows = ShieldMetric.entries.associateWith { RollingPercentiles(windowSize) }

    @Synchronized
    fun record(
        metric: ShieldMetric,
        millis: Long,
    ) {
        val window = windows.getValue(metric)
        window.add(millis.coerceAtLeast(0))
        val budget = metric.budgetP95Millis ?: return
        if (window.total % CHECK_EVERY == 0L) {
            val p95 = window.percentile(P95) ?: return
            if (p95 > budget) {
                warn("$metric p95 is $p95 ms, over the $budget ms budget (last ${window.size} samples)")
            }
        }
    }

    @Synchronized
    fun summary(): List<MetricSummary> =
        ShieldMetric.entries.map { metric ->
            val window = windows.getValue(metric)
            MetricSummary(metric, window.total, window.percentile(P50), window.percentile(P95))
        }

    @Synchronized
    fun clear() {
        windows.values.forEach(RollingPercentiles::clear)
    }

    companion object {
        /** Samples kept per metric: about a minute of busy scrolling at 3 frames a second. */
        const val WINDOW = 200

        /** How often the budget is checked, in samples. Also limits the warnings. */
        const val CHECK_EVERY = 50L

        const val P50 = 0.5
        const val P95 = 0.95
    }
}

/**
 * How covers followed scrolling (phone review item 16): covers moved by the view they follow,
 * covers dropped because their view was gone or scrolled off, and how long veils showed. Totals
 * since the shield started. In memory only: never stored, never sent.
 */
class MotionStats {
    var coversMoved: Long = 0
        private set
    var coversDropped: Long = 0
        private set
    var veils: Long = 0
        private set
    var veilMillis: Long = 0
        private set

    /** One round of view reads: [moved] covers moved with their views, [dropped] lost them. */
    @Synchronized
    fun onAnchorRound(
        moved: Int,
        dropped: Int,
    ) {
        coversMoved += moved
        coversDropped += dropped
    }

    /** A veil showed for [millis]. */
    @Synchronized
    fun onVeil(millis: Long) {
        veils++
        veilMillis += millis.coerceAtLeast(0)
    }

    @Synchronized
    fun summary(): String = "covers moved by anchor $coversMoved, covers dropped $coversDropped, veils $veils for $veilMillis ms"

    @Synchronized
    fun clear() {
        coversMoved = 0
        coversDropped = 0
        veils = 0
        veilMillis = 0
    }
}

/** Process-wide shield measurements for the app's Diagnostics screen. */
object ShieldDiagnostics {
    val metrics: ShieldMetrics = ShieldMetrics { Log.w("GhaddShield", it) }

    /** Item 16. Logged with the metric summary; the Diagnostics screen does not show it yet. */
    val motion: MotionStats = MotionStats()
}
