package com.ghadd.core.policy

import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.Gender
import com.ghadd.core.model.GenderTarget

enum class HideDecision { HIDE, SHOW }

/**
 * Decides whether one tracked person is hidden (decisions 0006, 0012).
 * Leans toward hiding: a person is shown only when the classifier is confident
 * they are not in the user's target, and the track is not new.
 */
object HidePolicy {
    /** Lowest classifier confidence that may reveal a person outside the target. */
    const val REVEAL_CONFIDENCE = 0.85f

    /** Frames a track must be seen before it may be revealed. One frame can be a partial view mid-scroll. */
    const val MIN_FRAMES_TO_REVEAL = 2

    /**
     * [gender] and [confidence] come from the classifier; use [Gender.UNKNOWN] and 0 before the
     * first classification. [framesSeen] counts the frames the track was matched in, including the first.
     */
    fun decide(
        gender: Gender,
        confidence: Float,
        framesSeen: Int,
        target: GenderTarget,
        hideAllPeople: Boolean,
    ): HideDecision {
        require(confidence in 0f..1f) { "confidence out of range: $confidence" }
        require(framesSeen >= 0) { "framesSeen must not be negative: $framesSeen" }
        if (hideAllPeople || target == GenderTarget.BOTH) return HideDecision.HIDE
        if (framesSeen < MIN_FRAMES_TO_REVEAL || confidence < REVEAL_CONFIDENCE) return HideDecision.HIDE
        val outsideTarget =
            when (gender) {
                Gender.FEMALE -> target == GenderTarget.MEN
                Gender.MALE -> target == GenderTarget.WOMEN
                Gender.UNKNOWN -> false
            }
        return if (outsideTarget) HideDecision.SHOW else HideDecision.HIDE
    }

    fun decide(
        gender: Gender,
        confidence: Float,
        framesSeen: Int,
        settings: FilterSettings,
    ): HideDecision = decide(gender, confidence, framesSeen, settings.genderTarget, settings.hideAllPeople)
}
