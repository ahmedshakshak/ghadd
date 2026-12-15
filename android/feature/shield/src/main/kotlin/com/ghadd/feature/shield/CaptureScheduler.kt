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
    private val capture: suspend () -> CaptureOutcome,
) {
    init {
        require(minIntervalMillis >= 0 && debounceMillis >= 0 && maxWaitMillis >= debounceMillis) { "bad timings" }
    }

    private var pending = false
    private var firstChangeAt = 0L
    private var lastChangeAt = 0L
    private var lastCaptureAt = Long.MIN_VALUE / 2
    private var job: Job? = null

    /** Captures started so far. For tests and logs. */
    var captures: Int = 0
        private set

    val isIdle: Boolean get() = job?.isActive != true

    /** The screen changed. A capture follows. */
    fun onScreenChanged() {
        val t = now()
        if (!pending) firstChangeAt = t
        pending = true
        lastChangeAt = t
        if (job?.isActive != true) job = scope.launch { loop() }
    }

    /** Drops pending work and cancels a running capture. */
    fun stop() {
        pending = false
        job?.cancel()
        job = null
    }

    private suspend fun loop() {
        while (pending) {
            val due = maxOf(minOf(lastChangeAt + debounceMillis, firstChangeAt + maxWaitMillis), lastCaptureAt + minIntervalMillis)
            val wait = due - now()
            if (wait > 0) {
                delay(wait)
                continue
            }
            pending = false
            lastCaptureAt = now()
            captures++
            if (capture() == CaptureOutcome.RETRY && !pending) {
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

        /** During a long scroll, capture at least this often. */
        const val MAX_WAIT_MILLIS = 340L
    }
}
