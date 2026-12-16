package com.ghadd.core.policy

import com.ghadd.core.model.Gender

/**
 * The classifier's answers for one tracked person, one per capture (decision 0042).
 * Kept as counts: the hide rule needs nothing else.
 *
 * [female] and [male] are sticky. Once one capture gives a label a probability of
 * [HidePolicy.TARGET_VOTE] or more, the flag stays for the track's whole life.
 */
data class Votes(
    /** Some capture gave the woman label at least [HidePolicy.TARGET_VOTE]. */
    val female: Boolean = false,
    /** Some capture gave the man label at least [HidePolicy.TARGET_VOTE]. */
    val male: Boolean = false,
    /** Captures that gave the woman label at least [HidePolicy.REVEAL_VOTE_CONFIDENCE]. */
    val sureFemale: Int = 0,
    /** Captures that gave the man label at least [HidePolicy.REVEAL_VOTE_CONFIDENCE]. */
    val sureMale: Int = 0,
) {
    /**
     * Adds one answer: [gender] with probability [confidence]. A [Gender.UNKNOWN] answer carries
     * no vote. With [newCapture] false (a second answer for the same capture), only the sticky
     * flags change: a reveal needs answers from different captures.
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
            female = female || pFemale >= HidePolicy.TARGET_VOTE,
            male = male || pMale >= HidePolicy.TARGET_VOTE,
            sureFemale = sureFemale + if (newCapture && pFemale >= sure) 1 else 0,
            sureMale = sureMale + if (newCapture && pMale >= sure) 1 else 0,
        )
    }

    /** The sticky flags of [other], a person that left where this one appeared. Reveal votes are not passed on. */
    fun inherit(other: Votes): Votes = copy(female = female || other.female, male = male || other.male)

    override fun toString(): String = "F${if (female) "!" else ""}$sureFemale M${if (male) "!" else ""}$sureMale"

    companion object {
        val NONE = Votes()
    }
}
