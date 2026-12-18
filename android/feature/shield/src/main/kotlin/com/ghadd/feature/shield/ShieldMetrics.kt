package com.ghadd.feature.shield

import android.util.Log
import com.ghadd.feature.shield.report.ShieldReportState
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

/** Item 24: what moved a cover between two checks while its list scrolled. */
enum class MoveSource {
    /** The view it follows (layer 1), read each frame (layer 2), or the other views of its list. */
    ANCHOR,

    /** The scroll distance the app reported. */
    DISTANCE,

    /** The velocity from the shift between two captures (layer 3). */
    SHIFT,

    /** Nothing: the cover stayed where the last check put it. */
    NONE,
}

/** Item 24: [MotionStats] for the Diagnostics screen. Pixels and microseconds; null before any sample. */
data class MotionSummary(
    val coversBy: Map<MoveSource, Long>,
    /** How far photos stuck out of their covers when a screenshot was taken while the list scrolled. */
    val lagSamples: Long,
    val lagMeanPx: Long?,
    val lagP50Px: Long?,
    val lagP95Px: Long?,
    /** Cost of one frame's view reads and cover update (layer 2). */
    val roundP50Micros: Long?,
    val roundP95Micros: Long?,
    /** Frame updates per second while lists scrolled. */
    val roundsPerSecond: Long?,
    /** Shifts measured between captures (layer 3), and how many were clear enough to use. */
    val shifts: Long,
    val confidentShifts: Long,
    val shiftP50Micros: Long?,
    val anchorsFound: Long,
    val anchorMisses: Long,
)

/**
 * How covers followed scrolling (phone review items 16, 24): covers moved by the view they follow,
 * covers dropped because their view was gone or scrolled off, how long veils showed, and per check
 * what had moved each cover and how far its photo stuck out of it. Also the frame updates' cost
 * and the frame shifts. Totals since the shield started. In memory only: never stored, never sent.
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

    private val coversBy = LongArray(MoveSource.entries.size)
    private val lags = RollingPercentiles(WINDOW)
    private var lagTotal = 0L
    private val rounds = RollingPercentiles(WINDOW)
    private var roundCount = 0L
    private var loopMillis = 0L
    private val shiftTimes = RollingPercentiles(WINDOW)
    private var shifts = 0L
    private var confidentShifts = 0L
    private var anchorsFound = 0L
    private val misses = LongArray(MISS_KINDS)

    /** One round of view reads: [moved] covers moved with their views, [dropped] lost them (item 24: the covers stay). */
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

    /** A check found a photo sticking [lagPx] out of its cover as the screenshot was taken; [source] had moved the cover. */
    @Synchronized
    fun onChecked(
        source: MoveSource,
        lagPx: Long,
    ) {
        coversBy[source.ordinal]++
        lags.add(lagPx.coerceAtLeast(0))
        lagTotal += lagPx.coerceAtLeast(0)
    }

    /** One frame's view reads and cover update took [micros]. */
    @Synchronized
    fun onRound(micros: Long) {
        rounds.add(micros.coerceAtLeast(0))
        roundCount++
    }

    /** The frame updates ran for [millis] while a list scrolled. */
    @Synchronized
    fun onLoop(millis: Long) {
        loopMillis += millis.coerceAtLeast(0)
    }

    /** The frames measured a shift in [micros]; [confident] when it was clear enough to use. */
    @Synchronized
    fun onShift(
        confident: Boolean,
        micros: Long,
    ) {
        shifts++
        if (confident) confidentShifts++
        shiftTimes.add(micros.coerceAtLeast(0))
    }

    /** A view was found for a cover. */
    @Synchronized
    fun onAnchorFound() {
        anchorsFound++
    }

    /** No view was found for a cover; [kind] is the [AnchorMiss] ordinal. */
    @Synchronized
    internal fun onAnchorMiss(kind: AnchorMiss) {
        misses[kind.ordinal]++
    }

    @Synchronized
    fun snapshot(): MotionSummary =
        MotionSummary(
            coversBy = MoveSource.entries.associateWith { coversBy[it.ordinal] },
            lagSamples = lags.total,
            lagMeanPx = if (lags.total > 0) lagTotal / lags.total else null,
            lagP50Px = lags.percentile(ShieldMetrics.P50),
            lagP95Px = lags.percentile(ShieldMetrics.P95),
            roundP50Micros = rounds.percentile(ShieldMetrics.P50),
            roundP95Micros = rounds.percentile(ShieldMetrics.P95),
            roundsPerSecond = if (loopMillis >= MIN_LOOP_MILLIS) roundCount * 1_000 / loopMillis else null,
            shifts = shifts,
            confidentShifts = confidentShifts,
            shiftP50Micros = shiftTimes.percentile(ShieldMetrics.P50),
            anchorsFound = anchorsFound,
            anchorMisses = misses.sum(),
        )

    @Synchronized
    fun summary(): String {
        val s = snapshot()
        val by = MoveSource.entries.joinToString(", ") { "${it.name.lowercase()} ${s.coversBy[it]}" }
        val missText = AnchorMiss.entries.joinToString(", ") { "${it.name.lowercase()} ${misses[it.ordinal]}" }
        return "covers moved by anchor $coversMoved, covers that lost their view $coversDropped, veils $veils for $veilMillis ms; " +
            "at checks: $by; lag px mean ${s.lagMeanPx} p50 ${s.lagP50Px} p95 ${s.lagP95Px} (n ${s.lagSamples}); " +
            "frame updates ${s.roundsPerSecond}/s, cost us p50 ${s.roundP50Micros} p95 ${s.roundP95Micros}; " +
            "shifts ${s.confidentShifts}/${s.shifts} clear, us p50 ${s.shiftP50Micros}; " +
            "anchors found ${s.anchorsFound}, missed ($missText)"
    }

    @Synchronized
    fun clear() {
        coversMoved = 0
        coversDropped = 0
        veils = 0
        veilMillis = 0
        coversBy.fill(0)
        lags.clear()
        lagTotal = 0
        rounds.clear()
        roundCount = 0
        loopMillis = 0
        shiftTimes.clear()
        shifts = 0
        confidentShifts = 0
        anchorsFound = 0
        misses.fill(0)
    }

    private companion object {
        const val WINDOW = 200
        val MISS_KINDS = AnchorMiss.entries.size

        /** Frame rates over less loop time than this are noise. */
        const val MIN_LOOP_MILLIS = 200L
    }
}

/** Process-wide shield measurements for the app's Diagnostics screen. */
object ShieldDiagnostics {
    val metrics: ShieldMetrics = ShieldMetrics { Log.w("GhaddShield", it) }

    /** Items 16, 24. Logged with the metric summary and shown on the Diagnostics screen. */
    val motion: MotionStats = MotionStats()

    /** Decision 0046 (amended 2026-12-18): the shield's state for `report.json`. */
    val report: ShieldReportState = ShieldReportState()
}
