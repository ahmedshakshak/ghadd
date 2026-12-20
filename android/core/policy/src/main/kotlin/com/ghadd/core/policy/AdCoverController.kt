package com.ghadd.core.policy

import com.ghadd.core.model.BoundingBox
import com.ghadd.core.model.CloseButtonDelay

/** Monotonic milliseconds, for example `SystemClock.elapsedRealtime()`. Tests pass a fake. */
fun interface Clock {
    fun nowMillis(): Long
}

enum class CheckResult {
    /** Nobody to hide, on a frame with content. */
    SAFE,

    /** Someone needs hiding. Final: the ad stays covered until it ends. */
    FLAGGED,

    /** Not sure yet: a person seen once, or a blank or black frame while the ad loads. Not safe. */
    UNSURE,
}

/** What the overlay draws over one ad. */
sealed interface CoverState {
    /** The whole ad is covered. */
    data object Covered : CoverState

    /** Covered, with a hole over the close button so the user can tap it. */
    data class CloseButtonCutout(
        val bounds: BoundingBox,
    ) : CoverState

    /** No close button found in time. The edges are uncovered so the user can find it. */
    data object EdgesUncovered : CoverState

    /** A rewarded ad stays covered and shows the time left. */
    data class RewardedCountdown(
        val remainingMillis: Long,
    ) : CoverState

    /** Checked and safe: the cover is gone. */
    data object Revealed : CoverState

    /** The ad window closed. Final. */
    data object Ended : CoverState
}

/**
 * State machine for one covered ad (decisions 0011, 0014; phone review items 15 and 23). Covered
 * first; a found close button gets a cut-out; with no button, the edges uncover after
 * [closeButtonDelay]. The ad settles before it shows (item 23): it is revealed only after
 * [SETTLE_CHECKS] safe checks in a row, the last [SETTLE_MILLIS] or more after it opened. A flagged
 * check covers it again, also after a reveal, and keeps it covered until the ad ends: a later safe
 * check never lifts it. Rewarded ads show a countdown instead of uncovering edges. After
 * [PEEK_AFTER_MILLIS] the corners open (item 27). Never taps anything. Not thread-safe.
 *
 * Decision 0047: with [keepCovered] the ad is flagged from the start, so it stays covered until it
 * ends: the user chose "Keep it covered to the end". With [cornerPeek] off the corners never open.
 * Decision 0060: Android 11 to 13 peek at the ad instead of checking it 3 times, so one safe check
 * there reveals it ([settleChecks] 1). The 2 s still hold.
 */
class AdCoverController(
    private val clock: Clock,
    private val closeButtonDelay: CloseButtonDelay,
    rewarded: Boolean = false,
    keepCovered: Boolean = false,
    private val cornerPeek: Boolean = true,
    private val settleChecks: Int = SETTLE_CHECKS,
) {
    init {
        require(settleChecks >= 1) { "settleChecks must be at least 1" }
    }

    private val startedAt = clock.nowMillis()

    /** When the ad opened, on the [clock]. */
    val openedAtMillis: Long get() = startedAt
    private var closeButton: BoundingBox? = null
    private var safeInARow = 0
    private var revealed = false
    private var flagged = keepCovered
    private var ended = false
    private var rewardedEndsAt: Long? = if (rewarded) startedAt + MAX_REWARDED_MILLIS else null

    val isFlagged: Boolean get() = flagged

    /** True until the ad is revealed, flagged or ended: its first checks are still running (item 23). */
    val isSettling: Boolean get() = !revealed && !flagged && !ended

    /**
     * Item 27: small squares at the ad's four corners open [PEEK_AFTER_MILLIS] after it opened, while
     * it is covered, and stay open until it ends, so the user can find a Close button no check found.
     * The shield keeps a corner closed while a hidden person reaches into it.
     */
    val cornersOpen: Boolean get() = cornerPeek && cornersDue

    /** Item 27: when the corners open, while the ad is covered and they are still closed; else null. */
    val cornersOpenAtMillis: Long? get() = if (cornerPeek && isCovered && !cornersOpen) startedAt + PEEK_AFTER_MILLIS else null

    /** The corners would be open now if the user had not switched the corner peek off (decision 0047). */
    val cornersDue: Boolean get() = isCovered && clock.nowMillis() - startedAt >= PEEK_AFTER_MILLIS

    private val isCovered: Boolean get() = !ended && (flagged || !revealed)

    val state: CoverState get() = stateAt(clock.nowMillis())

    /** When [state] next changes without an event, or null. The shield schedules a redraw then. */
    val nextChangeAtMillis: Long?
        get() =
            when (stateAt(clock.nowMillis())) {
                CoverState.Covered -> startedAt + delayMillis
                is CoverState.RewardedCountdown -> rewardedEndsAt
                else -> null
            }

    private val delayMillis: Long get() = closeButtonDelay.seconds * 1_000L

    /** A close button was found, or lost when [bounds] is null. From [CloseButtonFinder] or [XShapeDetector]. */
    fun onCloseButton(bounds: BoundingBox?) {
        if (!ended) closeButton = bounds
    }

    /**
     * The shield checked the ad's pixels. Flagged is final: a later safe check does not reveal. An
     * unsure check starts the safe checks again (item 23).
     */
    fun onChecked(result: CheckResult) {
        if (ended) return
        when (result) {
            CheckResult.SAFE -> {
                safeInARow++
                if (safeInARow >= settleChecks && clock.nowMillis() - startedAt >= SETTLE_MILLIS) revealed = true
            }
            CheckResult.FLAGGED -> flagged = true
            CheckResult.UNSURE -> safeInARow = 0
        }
    }

    /** The ad turned out to be rewarded. [remainingMillis] if the ad shows it, else the cap. */
    fun onRewarded(remainingMillis: Long? = null) {
        if (ended) return
        require(remainingMillis == null || remainingMillis >= 0) { "remainingMillis must not be negative" }
        rewardedEndsAt = clock.nowMillis() + (remainingMillis ?: MAX_REWARDED_MILLIS).coerceAtMost(MAX_REWARDED_MILLIS)
    }

    fun onAdEnded() {
        ended = true
    }

    private fun stateAt(now: Long): CoverState {
        val button = closeButton
        val rewardEnd = rewardedEndsAt
        return when {
            ended -> CoverState.Ended
            revealed && !flagged -> CoverState.Revealed
            button != null -> CoverState.CloseButtonCutout(button)
            rewardEnd != null && now < rewardEnd -> CoverState.RewardedCountdown(rewardEnd - now)
            now - startedAt >= delayMillis -> CoverState.EdgesUncovered
            else -> CoverState.Covered
        }
    }

    companion object {
        /** Longest a rewarded ad stays fully covered, so a missed end event never traps the user. */
        const val MAX_REWARDED_MILLIS = 60_000L

        /**
         * Item 23: an ad stays covered for at least this long after it opens. Its first frames are
         * often a loading screen with nobody in it; the people come a moment later.
         */
        const val SETTLE_MILLIS = 2_000L

        /** Item 23: safe checks in a row an ad needs before it shows. */
        const val SETTLE_CHECKS = 3

        /** Item 27: the corners of a covered ad open this long after it opened. Ad X buttons often show by then. */
        const val PEEK_AFTER_MILLIS = 5_000L
    }
}
