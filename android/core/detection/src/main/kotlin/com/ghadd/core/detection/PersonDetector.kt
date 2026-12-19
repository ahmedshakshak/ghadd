package com.ghadd.core.detection

import com.ghadd.core.model.BoundingBox
import com.ghadd.core.model.Gender
import java.io.Closeable

/** One person found in a frame. [box] is in screen pixels. [score] is the detector's confidence, 0 to 1. */
data class Detection(
    val box: BoundingBox,
    val score: Float,
)

/** The classifier's answer for one person. [confidence] is the probability of [gender], 0 to 1. */
data class GenderResult(
    val gender: Gender,
    val confidence: Float,
) {
    companion object {
        val UNKNOWN = GenderResult(Gender.UNKNOWN, 0f)
    }
}

/**
 * Finds whole people in a frame (decision 0006).
 * Not thread-safe: create, use and close an instance on one thread.
 */
interface PersonDetector : Closeable {
    /** People in [frame], best first, with boxes in screen pixels. */
    fun detect(frame: PixelFrame): List<Detection>

    /** Nanoseconds the last [detect] call spent preparing the model input. 0 when not measured. */
    val lastPreprocessNanos: Long get() = 0L
}

/**
 * Guesses the gender of one person crop (decisions 0006, 0012).
 * Not thread-safe: create, use and close an instance on one thread.
 */
interface GenderClassifier : Closeable {
    /** Classifies the crop of [frame] inside [box], in screen pixels. */
    fun classify(
        frame: PixelFrame,
        box: BoundingBox,
    ): GenderResult

    /**
     * As [classify]. [stopOn] is the label that hides the person: a classifier may stop early once it
     * is sure of it (decision 0043). Null: no early stop.
     */
    fun classify(
        frame: PixelFrame,
        box: BoundingBox,
        stopOn: Gender?,
    ): GenderResult = classify(frame, box)

    /**
     * Light mode (decision 0055): the face path only, with no body run. A classifier with a face path
     * looks for a usable face and classifies it; no usable face gives [GenderResult.UNKNOWN]. A face
     * answer for [hideOn] counts as it is; any other needs `faceSure`. A classifier without a face path
     * has only the body, so it classifies the body as [classify] does.
     */
    fun classifyFaceOnly(
        frame: PixelFrame,
        box: BoundingBox,
        hideOn: Gender? = null,
    ): GenderResult = classify(frame, box)
}
