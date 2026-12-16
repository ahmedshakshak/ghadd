package com.ghadd.core.policy

import com.ghadd.core.model.BoundingBox
import com.ghadd.core.model.CloseButtonDelay

/** Monotonic milliseconds, for example `SystemClock.elapsedRealtime()`. Tests pass a fake. */
fun interface Clock {
    fun nowMillis(): Long
}

enum class CheckResult { SAFE, FLAGGED }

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
 * State machine for one covered ad (decisions 0011, 0014; phone review item 15, option B). Covered
 * first; a found close button gets a cut-out; with no button, the edges uncover after
 * [closeButtonDelay]. A safe check reveals the ad. A flagged check covers it again, also after a
 * reveal, and keeps it covered until the ad ends: a later safe check never lifts it. Rewarded ads
 * show a countdown instead of uncovering edges. Never taps anything. Not thread-safe.
 */
class AdCoverController(
    private val clock: Clock,
    private val closeButtonDelay: CloseButtonDelay,
    rewarded: Boolean = false,
) {
    private val startedAt = clock.nowMillis()
    private var closeButton: BoundingBox? = null
    private var checkedSafe = false
    private var flagged = false
    private var ended = false
    private var rewardedEndsAt: Long? = if (rewarded) startedAt + MAX_REWARDED_MILLIS else null

    val isFlagged: Boolean get() = flagged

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

    /** The shield checked the ad's pixels. Flagged is final: a later safe check does not reveal. */
    fun onChecked(result: CheckResult) {
        if (ended) return
        when (result) {
            CheckResult.SAFE -> checkedSafe = true
            CheckResult.FLAGGED -> flagged = true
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
            checkedSafe && !flagged -> CoverState.Revealed
            button != null -> CoverState.CloseButtonCutout(button)
            rewardEnd != null && now < rewardEnd -> CoverState.RewardedCountdown(rewardEnd - now)
            now - startedAt >= delayMillis -> CoverState.EdgesUncovered
            else -> CoverState.Covered
        }
    }

    companion object {
        /** Longest a rewarded ad stays fully covered, so a missed end event never traps the user. */
        const val MAX_REWARDED_MILLIS = 60_000L
    }
}
