package com.ghadd.core.policy

import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.GenderTarget

enum class HideDecision { HIDE, SHOW }

/**
 * Decides whether one tracked person is hidden (decisions 0006, 0012, 0042, 0044).
 * Leans toward hiding. One confident wrong answer must never reveal a person:
 *
 * - A person is shown only when [REVEAL_VOTES] answers from different captures give the
 *   non-target label at least [REVEAL_VOTE_CONFIDENCE] each.
 * - One answer for the target label at the user's threshold ([FilterSettings.hideThreshold],
 *   0.50 to 0.90, default 0.70) or more hides the person for good.
 */
object HidePolicy {
    /** The lowest threshold a user can choose. An answer below it never counts for its label. */
    const val MIN_TARGET_VOTE = FilterSettings.MIN_HIDE_SENSITIVITY

    /** Lowest probability of the non-target label that counts as a vote to reveal. */
    const val REVEAL_VOTE_CONFIDENCE = 0.92f

    /** Reveal votes from different captures needed to show a person. So a track seen in fewer frames is hidden. */
    const val REVEAL_VOTES = 2

    /**
     * True when some answer gave [target] at least [threshold]: the person stays hidden for the
     * track's whole life.
     */
    fun targetVoted(
        votes: Votes,
        target: GenderTarget,
        threshold: Float = FilterSettings.DEFAULT_HIDE_SENSITIVITY,
    ): Boolean =
        when (target) {
            GenderTarget.WOMEN -> votes.female && votes.topFemale >= threshold
            GenderTarget.MEN -> votes.male && votes.topMale >= threshold
            GenderTarget.BOTH -> true
        }

    fun decide(
        votes: Votes,
        target: GenderTarget,
        hideAllPeople: Boolean,
        threshold: Float = FilterSettings.DEFAULT_HIDE_SENSITIVITY,
    ): HideDecision {
        if (hideAllPeople || target == GenderTarget.BOTH) return HideDecision.HIDE
        if (targetVoted(votes, target, threshold)) return HideDecision.HIDE
        val reveal = if (target == GenderTarget.WOMEN) votes.sureMale else votes.sureFemale
        return if (reveal >= REVEAL_VOTES) HideDecision.SHOW else HideDecision.HIDE
    }

    fun decide(
        votes: Votes,
        settings: FilterSettings,
    ): HideDecision = decide(votes, settings.genderTarget, settings.hideAllPeople, settings.hideThreshold)
}
