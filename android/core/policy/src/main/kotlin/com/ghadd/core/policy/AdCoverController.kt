package com.ghadd.core.policy

import com.ghadd.core.model.BoundingBox
import com.ghadd.core.model.CloseButtonDelay

/** Monotonic milliseconds, for example `SystemClock.elapsedRealtime()`. Tests pass a fake. */
fun interface Clock {
    fun nowMillis(): Long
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

    /** The ad window closed. Final. */
    data object Ended : CoverState
}

/**
 * State machine for one covered ad (decisions 0011, 0014). Covered first; a found close button gets
 * a cut-out; with no button, the edges uncover after [closeButtonDelay]. Rewarded ads show a
 * countdown instead of uncovering edges. The cover lasts until the ad screen closes: a capture that
 * looks safe never lifts it (phone review item 15). Never taps anything. Not thread-safe.
 */
class AdCoverController(
    private val clock: Clock,
    private val closeButtonDelay: CloseButtonDelay,
    rewarded: Boolean = false,
) {
    private val startedAt = clock.nowMillis()
    private var closeButton: BoundingBox? = null
    private var ended = false
    private var rewardedEndsAt: Long? = if (rewarded) startedAt + MAX_REWARDED_MILLIS else null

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
