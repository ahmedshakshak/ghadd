package com.ghadd.core.policy

import com.ghadd.core.model.Gender
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * The classifier's answers for one tracked person, one per capture (decisions 0042, 0044, 0053).
 * Kept as the strongest answer per label, counts of sure answers and the first capture's agreeing
 * heads: the hide rule needs nothing else.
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
    /** First capture only: the weaker of the face and body probabilities when both gave the woman label; else 0 (decision 0053). */
    val bothFemale: Float = 0f,
    /** First capture only: the weaker of the face and body probabilities when both gave the man label; else 0 (decision 0053). */
    val bothMale: Float = 0f,
    /**
     * Decision 0062: what the captures with a usable face said. Null: none yet. The first "no" stays for
     * the track's whole life, so a person who is not a baby gets one chance to look like one, not many.
     */
    val baby: Boolean? = null,
) {
    /** Every capture with a usable face so far showed a baby, 0 to 2 years. */
    val isBaby: Boolean get() = baby == true

    /** Some answer could count for the woman label at the most sensitive setting. */
    val female: Boolean get() = topFemale >= HidePolicy.MIN_TARGET_VOTE

    /** Some answer could count for the man label at the most sensitive setting. */
    val male: Boolean get() = topMale >= HidePolicy.MIN_TARGET_VOTE

    /**
     * Adds one answer: [gender] with probability [confidence]. A [Gender.UNKNOWN] answer carries
     * no vote. With [newCapture] false (a second answer for the same capture), only the strongest
     * answers change: a reveal needs answers from different captures.
     * [agreement] is the weaker of the face and body probabilities for [gender] when both gave it.
     * Pass it for a track's first capture only, else 0 (decision 0053).
     */
    fun add(
        gender: Gender,
        confidence: Float,
        newCapture: Boolean = true,
        agreement: Float = 0f,
    ): Votes {
        if (gender == Gender.UNKNOWN) return this
        val pFemale = if (gender == Gender.FEMALE) confidence else 1f - confidence
        val pMale = if (gender == Gender.MALE) confidence else 1f - confidence
        val sure = HidePolicy.REVEAL_VOTE_CONFIDENCE
        return copy(
            topFemale = if (pFemale >= HidePolicy.MIN_TARGET_VOTE) max(topFemale, pFemale) else topFemale,
            topMale = if (pMale >= HidePolicy.MIN_TARGET_VOTE) max(topMale, pMale) else topMale,
            sureFemale = sureFemale + if (newCapture && pFemale >= sure) 1 else 0,
            sureMale = sureMale + if (newCapture && pMale >= sure) 1 else 0,
            bothFemale = if (gender == Gender.FEMALE) max(bothFemale, agreement) else bothFemale,
            bothMale = if (gender == Gender.MALE) max(bothMale, agreement) else bothMale,
        )
    }

    /** Adds one capture's baby answer (decision 0062). Null, no usable face, changes nothing. */
    fun addBaby(answer: Boolean?): Votes = if (answer == null || baby == false) this else copy(baby = answer)

    /** The strongest answers of [other], a person that left where this one appeared. Reveal votes and agreeing heads are not passed on. */
    fun inherit(other: Votes): Votes = copy(topFemale = max(topFemale, other.topFemale), topMale = max(topMale, other.topMale))

    /**
     * For debug logs: sure answers per label, then the strongest answer in percent, as "F1@97 M0".
     * Agreeing heads follow as "both M@95" (decision 0053), then "baby" (decision 0062).
     */
    override fun toString(): String =
        "F$sureFemale${top(topFemale)} M$sureMale${top(topMale)}" +
            (if (bothFemale > 0f) " both F${top(bothFemale)}" else "") +
            (if (bothMale > 0f) " both M${top(bothMale)}" else "") +
            (if (isBaby) " baby" else "")

    private fun top(p: Float): String = if (p > 0f) "@${(p * 100).roundToInt()}" else ""

    companion object {
        val NONE = Votes()
    }
}
