package com.ghadd.core.policy

import com.ghadd.core.model.BoundingBox
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.Gender
import com.ghadd.core.model.GenderTarget

/** One person followed across frames. Only [Tracker] changes it. */
class Track internal constructor(
    val id: Int,
    box: BoundingBox,
) {
    var box: BoundingBox = box
        internal set

    /** Frames this track was matched in, including the first. */
    var framesSeen: Int = 1
        internal set

    /** Consecutive frames without a match. 0 means the person is on screen now. */
    var missedFrames: Int = 0
        internal set

    /** Of the last [missedFrames], how many found the person's picture again, moved ([Tracker.follow]). */
    var followedFrames: Int = 0
        internal set

    /** The last answer, or [Gender.UNKNOWN] before the first one. */
    var gender: Gender = Gender.UNKNOWN
        internal set

    /** Probability of [gender] in the last answer. */
    var confidence: Float = 0f
        internal set

    /** Where the last answer came from: the face or the body (decision 0043). */
    var source: AnswerSource = AnswerSource.BODY
        internal set

    /** Every answer so far, one per capture, plus the strongest answers of a person who left here (decision 0042). */
    var votes: Votes = Votes.NONE
        internal set

    /** Frame of the last classification, or -1 before the first one. */
    var classifiedAtFrame: Long = -1
        internal set

    /** Box area at the last classification. */
    var classifiedArea: Float = 0f
        internal set

    /** True when the shield should run the gender classifier on this track's crop now. */
    var needsClassification: Boolean = true
        internal set

    /** The tracker's next id when this track was last seen. Tracks with this id or higher never saw it on screen. */
    internal var nextIdWhenSeen: Int = id + 1

    val isVisible: Boolean get() = missedFrames == 0

    /** Missed, but their picture was found in every frame since: [box] is where they are now. */
    val isFollowed: Boolean get() = missedFrames > 0 && followedFrames == missedFrames

    /** Missed in this frame only, or followed in every one before it, and not for too long. */
    val canFollow: Boolean get() = missedFrames == followedFrames + 1 && followedFrames < Tracker.MAX_FOLLOWED_FRAMES

    /**
     * [threshold] is the user's sticky-hide threshold ([FilterSettings.hideThreshold]).
     * [safetyCheckFirst] is [FilterSettings.safetyCheckFirstEffective] (decision 0053).
     * [rest] is true when light mode does not check this person; [coverRest] is
     * [FilterSettings.coverRestEffective] (decision 0055).
     */
    fun decide(
        target: GenderTarget,
        hideAllPeople: Boolean,
        threshold: Float = FilterSettings.DEFAULT_HIDE_SENSITIVITY,
        safetyCheckFirst: Boolean = true,
        rest: Boolean = false,
        coverRest: Boolean = true,
        light: Boolean = false,
    ): HideDecision = HidePolicy.decide(votes, target, hideAllPeople, threshold, safetyCheckFirst, rest, coverRest, light)

    /** Why [decide] gives what it gives, for debug logs. */
    fun rule(
        target: GenderTarget,
        hideAllPeople: Boolean,
        threshold: Float = FilterSettings.DEFAULT_HIDE_SENSITIVITY,
        safetyCheckFirst: Boolean = true,
        rest: Boolean = false,
        coverRest: Boolean = true,
        light: Boolean = false,
    ): HideRule = HidePolicy.rule(votes, target, hideAllPeople, threshold, safetyCheckFirst, rest, coverRest, light)

    override fun toString(): String =
        "Track(id=$id, box=$box, seen=$framesSeen, missed=$missedFrames, $gender@$confidence ${source.label}, votes $votes)"
}
