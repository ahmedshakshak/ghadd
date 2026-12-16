package com.ghadd.core.policy

import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.GenderTarget

enum class HideDecision { HIDE, SHOW }

/**
 * Decides whether one tracked person is hidden (decisions 0006, 0012, 0042).
 * Leans toward hiding. One confident wrong answer must never reveal a person:
 *
 * - A person is shown only when [REVEAL_VOTES] answers from different captures give the
 *   non-target label at least [REVEAL_VOTE_CONFIDENCE] each.
 * - One answer for the target label at [TARGET_VOTE] or more hides the person for good.
 */
object HidePolicy {
    /** An answer that gives the target label at least this probability hides the person for good. */
    const val TARGET_VOTE = 0.5f

    /** Lowest probability of the non-target label that counts as a vote to reveal. */
    const val REVEAL_VOTE_CONFIDENCE = 0.92f

    /** Reveal votes from different captures needed to show a person. So a track seen in fewer frames is hidden. */
    const val REVEAL_VOTES = 2

    /** True when some answer voted for [target]: the person stays hidden for the track's whole life. */
    fun targetVoted(
        votes: Votes,
        target: GenderTarget,
    ): Boolean =
        when (target) {
            GenderTarget.WOMEN -> votes.female
            GenderTarget.MEN -> votes.male
            GenderTarget.BOTH -> true
        }

    fun decide(
        votes: Votes,
        target: GenderTarget,
        hideAllPeople: Boolean,
    ): HideDecision {
        if (hideAllPeople || target == GenderTarget.BOTH) return HideDecision.HIDE
        if (targetVoted(votes, target)) return HideDecision.HIDE
        val reveal = if (target == GenderTarget.WOMEN) votes.sureMale else votes.sureFemale
        return if (reveal >= REVEAL_VOTES) HideDecision.SHOW else HideDecision.HIDE
    }

    fun decide(
        votes: Votes,
        settings: FilterSettings,
    ): HideDecision = decide(votes, settings.genderTarget, settings.hideAllPeople)
}
