package com.ghadd.core.policy

import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.GenderTarget

enum class HideDecision { HIDE, SHOW }

/** The rule behind one [HideDecision], for debug logs and reports (decision 0046). */
enum class HideRule(
    val decision: HideDecision,
) {
    /** All people, or "hide all people": no gender check. */
    ALL_PEOPLE(HideDecision.HIDE),

    /** The face is a baby's, 0 to 2 years: shown (decision 0062). */
    BABY(HideDecision.SHOW),

    /** One answer gave the target label at the user's sensitivity or more: hidden for good. */
    TARGET_VOTE(HideDecision.HIDE),

    /** Two sure answers for the other label, from different captures: shown. */
    TWO_SURE_VOTES(HideDecision.SHOW),

    /** Light mode: one sure face answer for the other label: shown (decision 0055, amended 2026-12-20). */
    ONE_SURE_FACE(HideDecision.SHOW),

    /**
     * The track's first capture: the face and the body both gave the other label, each sure. Shown,
     * but provisional: each new capture checks the person again (decision 0053).
     */
    AGREEING_HEADS(HideDecision.SHOW),

    /** Light mode: not among the biggest people, so never checked; "Cover the rest" is on (decision 0055). */
    REST_COVERED(HideDecision.HIDE),

    /** Light mode: not among the biggest people, so never checked; "Cover the rest" is off (decision 0055). */
    REST_SHOWN(HideDecision.SHOW),

    /** Fewer than two sure answers yet: hidden while unsure (lean toward hiding). */
    NOT_SURE_YET(HideDecision.HIDE),

    /** Fewer than two sure answers yet, with Safety check first off: shown while checked (decision 0053). */
    CHECKING(HideDecision.SHOW),
}

/**
 * Decides whether one tracked person is hidden (decisions 0006, 0012, 0042, 0044, 0053, 0055, 0062).
 * Leans toward hiding. One confident wrong answer must never reveal a person:
 *
 * - A person is shown when [REVEAL_VOTES] answers from different captures give the
 *   non-target label at least [REVEAL_VOTE_CONFIDENCE] each.
 * - Or when, on the track's first capture, the face and the body both give the non-target label
 *   at least [EARLY_REVEAL_CONFIDENCE]: two heads on two crops agree. Provisional until a second sure vote.
 * - One answer for the target label at the user's threshold ([FilterSettings.hideThreshold],
 *   0.50 to 0.90, default 0.70) or more hides the person for good.
 * - A baby (0 to 2 years) is shown, whatever the answers for a label ([Votes.isBaby], decision 0062).
 *   Everybody older, children included, follows the rules here. All people still hides babies.
 * - With Safety check first off ([FilterSettings.safetyCheckFirstEffective]), a person not decided
 *   yet is shown while checked. Only a target answer hides them. In a risky moment the shield asks
 *   as with the switch on: that person stays covered until decided (amended 2026-12-22).
 * - In light mode, a person outside the biggest people ([BiggestPeople]) is never checked. They are
 *   covered or shown by "Cover the rest" ([FilterSettings.coverRestEffective]). Their own earlier
 *   answers still count: a target vote keeps them hidden.
 */
object HidePolicy {
    /** The lowest threshold a user can choose. An answer below it never counts for its label. */
    const val MIN_TARGET_VOTE = FilterSettings.MIN_HIDE_SENSITIVITY

    /** Lowest probability of the non-target label that counts as a vote to reveal. */
    const val REVEAL_VOTE_CONFIDENCE = 0.92f

    /** Reveal votes from different captures needed to show a person. So a track seen in fewer frames is hidden. */
    const val REVEAL_VOTES = 2

    /** Lowest probability of the non-target label from both the face and the body for [HideRule.AGREEING_HEADS]. */
    const val EARLY_REVEAL_CONFIDENCE = 0.92f

    /** False turns [HideRule.AGREEING_HEADS] off: [Tracker] then records no agreeing heads (decision 0053). */
    const val AGREEING_HEADS_ON = true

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
        safetyCheckFirst: Boolean = true,
        rest: Boolean = false,
        coverRest: Boolean = true,
        light: Boolean = false,
    ): HideDecision = rule(votes, target, hideAllPeople, threshold, safetyCheckFirst, rest, coverRest, light).decision

    /**
     * The rule that decides, in the order [decide] applies them. [rest] is true for a person light
     * mode does not check; [coverRest] is [FilterSettings.coverRestEffective] (decision 0055).
     * [light] is true in light mode: one sure face answer shows the person (amended 2026-12-20).
     */
    fun rule(
        votes: Votes,
        target: GenderTarget,
        hideAllPeople: Boolean,
        threshold: Float = FilterSettings.DEFAULT_HIDE_SENSITIVITY,
        safetyCheckFirst: Boolean = true,
        rest: Boolean = false,
        coverRest: Boolean = true,
        light: Boolean = false,
    ): HideRule {
        if (hideAllPeople || target == GenderTarget.BOTH) return HideRule.ALL_PEOPLE
        if (votes.isBaby) return HideRule.BABY
        if (targetVoted(votes, target, threshold)) return HideRule.TARGET_VOTE
        val reveal = if (target == GenderTarget.WOMEN) votes.sureMale else votes.sureFemale
        if (reveal >= REVEAL_VOTES) return HideRule.TWO_SURE_VOTES
        if (light && !rest && reveal >= 1) return HideRule.ONE_SURE_FACE
        val agreed = if (target == GenderTarget.WOMEN) votes.bothMale else votes.bothFemale
        return when {
            agreed >= EARLY_REVEAL_CONFIDENCE -> HideRule.AGREEING_HEADS
            rest -> if (coverRest) HideRule.REST_COVERED else HideRule.REST_SHOWN
            safetyCheckFirst -> HideRule.NOT_SURE_YET
            else -> HideRule.CHECKING
        }
    }

    fun decide(
        votes: Votes,
        settings: FilterSettings,
    ): HideDecision =
        decide(votes, settings.genderTarget, settings.hideAllPeople, settings.hideThreshold, settings.safetyCheckFirstEffective)
}
