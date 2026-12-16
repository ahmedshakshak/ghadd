package com.ghadd.feature.shield

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What one capture attempt reports back to [CaptureScheduler]. */
enum class CaptureOutcome {
    DONE,

    /** Android refused: too soon after the last screenshot. Try again after the interval. */
    RETRY,
}

/**
 * Decides when to capture the screen (decision 0029).
 *
 * - Captures only after [onScreenChanged]. With no changes it does nothing.
 * - Debounce: waits until changes pause for [debounceMillis], but never longer than
 *   [maxWaitMillis] after the first change, so a long scroll is still checked.
 * - Rate limit: captures start at least [minIntervalMillis] apart. Android allows about 3 per second.
 * - One capture at a time. Changes during a capture lead to exactly one more capture.
 * - Settle: after motion (a scroll), one capture starts at least [settleMillis] after the last
 *   motion event. Content can keep moving without events (a fling), so the scene is checked once
 *   it has stopped (decision 0039).
 * - Urgent: a change marked urgent skips the debounce; only the rate limit applies. Used while a
 *   DNS ad hint is fresh (phone review item 15c).
 *
 * Runs on [scope], normally the main thread. [now] must use the same clock as [delay]
 * (`SystemClock.uptimeMillis()` on Android, virtual time in tests).
 */
class CaptureScheduler(
    private val scope: CoroutineScope,
    private val now: () -> Long,
    private val minIntervalMillis: Long = MIN_INTERVAL_MILLIS,
    private val debounceMillis: Long = DEBOUNCE_MILLIS,
    private val maxWaitMillis: Long = MAX_WAIT_MILLIS,
    private val settleMillis: Long = SETTLE_MILLIS,
    private val capture: suspend () -> CaptureOutcome,
) {
    init {
        require(minIntervalMillis >= 0 && debounceMillis >= 0 && maxWaitMillis >= debounceMillis && settleMillis >= 0) { "bad timings" }
    }

    private var pending = false
    private var urgent = false
    private var firstChangeAt = 0L
    private var lastChangeAt = 0L
    private var lastCaptureAt = Long.MIN_VALUE / 2

    /** A capture must start at or after this time, or null when none is owed. */
    private var settleAt: Long? = null
    private var job: Job? = null

    /** Captures started so far. For tests and logs. */
    var captures: Int = 0
        private set

    val isIdle: Boolean get() = job?.isActive != true

    /** A capture is running now (item 25, debug logs). */
    var capturing: Boolean = false
        private set

    /** The last capture started less than [minIntervalMillis] ago, so the next one waits (item 25). */
    val rateLimited: Boolean get() = now() < lastCaptureAt + minIntervalMillis

    /**
     * The screen changed. A capture follows. [settle] marks motion: a settle capture is owed too.
     * [urgent] skips the debounce.
     */
    fun onScreenChanged(
        settle: Boolean = false,
        urgent: Boolean = false,
    ) {
        val t = now()
        if (!pending) firstChangeAt = t
        pending = true
        if (urgent) this.urgent = true
        lastChangeAt = t
        if (settle) settleAt = t + settleMillis
        if (job?.isActive != true) job = scope.launch { loop() }
    }

    /** Drops pending work and cancels a running capture. */
    fun stop() {
        pending = false
        urgent = false
        settleAt = null
        capturing = false
        job?.cancel()
        job = null
    }

    private suspend fun loop() {
        while (true) {
            val settle = settleAt
            if (settle != null && lastCaptureAt >= settle) settleAt = null
            val due =
                when {
                    pending && urgent -> maxOf(firstChangeAt, lastCaptureAt + minIntervalMillis)
                    pending -> maxOf(minOf(lastChangeAt + debounceMillis, firstChangeAt + maxWaitMillis), lastCaptureAt + minIntervalMillis)
                    settleAt != null -> maxOf(settleAt!!, lastCaptureAt + minIntervalMillis)
                    else -> return
                }
            val wait = due - now()
            if (wait > 0) {
                delay(wait)
                continue
            }
            pending = false
            urgent = false
            lastCaptureAt = now()
            captures++
            capturing = true
            val outcome =
                try {
                    capture()
                } finally {
                    capturing = false
                }
            if (outcome == CaptureOutcome.RETRY && !pending) {
                pending = true
                firstChangeAt = now()
                lastChangeAt = firstChangeAt
            }
        }
    }

    companion object {
        /** Android rejects screenshots closer than 333 ms; a small margin avoids that error. */
        const val MIN_INTERVAL_MILLIS = 340L

        /** Lets a change finish drawing before the capture. */
        const val DEBOUNCE_MILLIS = 80L

        /**
         * A burst of changes is captured at most this long after its first change, so a long
         * scroll is captured as often as Android allows (decision 0039; was 340 ms).
         */
        const val MAX_WAIT_MILLIS = 160L

        /** A fling keeps moving after its last event; the settle capture waits this long. */
        const val SETTLE_MILLIS = 300L
    }
}
