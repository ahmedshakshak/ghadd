package com.ghadd.core.policy

import com.ghadd.core.model.BoundingBox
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

    var gender: Gender = Gender.UNKNOWN
        internal set

    var confidence: Float = 0f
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

    val isVisible: Boolean get() = missedFrames == 0

    fun decide(
        target: GenderTarget,
        hideAllPeople: Boolean,
    ): HideDecision = HidePolicy.decide(gender, confidence, framesSeen, target, hideAllPeople)

    override fun toString(): String = "Track(id=$id, box=$box, seen=$framesSeen, missed=$missedFrames, $gender@$confidence)"
}
