package com.ghadd.feature.shield

/**
 * Item 25: notices when screen events keep coming but no capture starts. Fed only with events that
 * should lead to a capture. True from [onEvent] once [healAfterMillis] passed since the first such
 * event after the last capture started. Main thread only.
 */
internal class StallWatch(
    private val healAfterMillis: Long = HEAL_AFTER_MILLIS,
) {
    private var since: Long? = null

    /** An event that should lead to a capture. True when the shield should heal now. */
    fun onEvent(nowMillis: Long): Boolean {
        val first = since
        if (first == null) {
            since = nowMillis
            return false
        }
        if (nowMillis - first < healAfterMillis) return false
        since = null
        return true
    }

    fun onCaptureStarted() {
        since = null
    }

    /** The shield's state changed (pause, screen, front app): the wait starts again. */
    fun reset() {
        since = null
    }

    companion object {
        /**
         * Events with no capture for this long mean the shield is stuck. Captures start at most
         * 340 ms after an event, so 3 s is far past any normal wait.
         */
        const val HEAL_AFTER_MILLIS = 3_000L
    }
}

/** Item 25: waits between tries to read the front app from Android's window list. */
internal object SeedBackoff {
    const val FIRST_MILLIS = 200L
    const val MAX_MILLIS = 5_000L

    /** The wait before try [attempt] + 1: 0.2 s, doubling, at most 5 s. */
    fun delayMillis(attempt: Int): Long = (FIRST_MILLIS shl attempt.coerceIn(0, 5)).coerceAtMost(MAX_MILLIS)
}
