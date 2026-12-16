package com.ghadd.core.policy

import com.ghadd.core.model.Gender
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * The classifier's answers for one tracked person, one per capture (decisions 0042, 0044).
 * Kept as the strongest answer per label and counts of sure answers: the hide rule needs nothing else.
 *
 * [topFemale] and [topMale] only grow. [HidePolicy] compares them with the user's sensitivity, so a
 * person whose strongest target answer reaches it stays hidden for the track's whole life.
 */
data class Votes(
    /** The highest probability any capture gave the woman label, from [HidePolicy.MIN_TARGET_VOTE] up; else 0. */
    val topFemale: Float = 0f,
    /** The highest probability any capture gave the man label, from [HidePolicy.MIN_TARGET_VOTE] up; else 0. */
    val topMale: Float = 0f,
    /** Captures that gave the woman label at least [HidePolicy.REVEAL_VOTE_CONFIDENCE]. */
    val sureFemale: Int = 0,
    /** Captures that gave the man label at least [HidePolicy.REVEAL_VOTE_CONFIDENCE]. */
    val sureMale: Int = 0,
) {
    /** Some answer could count for the woman label at the most sensitive setting. */
    val female: Boolean get() = topFemale >= HidePolicy.MIN_TARGET_VOTE

    /** Some answer could count for the man label at the most sensitive setting. */
    val male: Boolean get() = topMale >= HidePolicy.MIN_TARGET_VOTE

    /**
     * Adds one answer: [gender] with probability [confidence]. A [Gender.UNKNOWN] answer carries
     * no vote. With [newCapture] false (a second answer for the same capture), only the strongest
     * answers change: a reveal needs answers from different captures.
     */
    fun add(
        gender: Gender,
        confidence: Float,
        newCapture: Boolean = true,
    ): Votes {
        if (gender == Gender.UNKNOWN) return this
        val pFemale = if (gender == Gender.FEMALE) confidence else 1f - confidence
        val pMale = if (gender == Gender.MALE) confidence else 1f - confidence
        val sure = HidePolicy.REVEAL_VOTE_CONFIDENCE
        return Votes(
            topFemale = if (pFemale >= HidePolicy.MIN_TARGET_VOTE) max(topFemale, pFemale) else topFemale,
            topMale = if (pMale >= HidePolicy.MIN_TARGET_VOTE) max(topMale, pMale) else topMale,
            sureFemale = sureFemale + if (newCapture && pFemale >= sure) 1 else 0,
            sureMale = sureMale + if (newCapture && pMale >= sure) 1 else 0,
        )
    }

    /** The strongest answers of [other], a person that left where this one appeared. Reveal votes are not passed on. */
    fun inherit(other: Votes): Votes = copy(topFemale = max(topFemale, other.topFemale), topMale = max(topMale, other.topMale))

    /** For debug logs: sure answers per label, then the strongest answer in percent, as "F1@97 M0". */
    override fun toString(): String = "F$sureFemale${top(topFemale)} M$sureMale${top(topMale)}"

    private fun top(p: Float): String = if (p > 0f) "@${(p * 100).roundToInt()}" else ""

    companion object {
        val NONE = Votes()
    }
}
