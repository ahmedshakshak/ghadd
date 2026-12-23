package com.ghadd.core.detection

import com.ghadd.core.model.BoundingBox
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.Gender
import com.ghadd.core.policy.HidePolicy
import kotlin.math.min

/**
 * Combines a body answer with a face answer (decision 0043). Pure. Mirrors `usable` and `combine` in
 * `ml/ghadd_ml/faces.py`.
 *
 * - No usable face: the body answer.
 * - No body answer: the face answer if it is sure (at least `faceSure`), else no answer.
 * - Face and body agree: the surer of the two.
 * - They disagree: the face answer when the face is at least `faceSure` sure and the body is less than
 *   `bodySure` sure. Otherwise [GenderResult.UNKNOWN]: no vote, so the person stays covered.
 *
 * The rule is the same for every target. A conflict gives no answer, so a face never reveals a person
 * whom the body model strongly puts in the other label.
 */
class FaceBodyFusion(
    private val fusion: ModelSpec.Fusion,
) {
    /** A face is usable when its score and its shorter side, in [frame] pixels, reach the limits. */
    fun usable(
        face: FaceDetection,
        frame: PixelFrame,
    ): Boolean {
        val side = min(face.box.width, face.box.height) / frame.screenScale
        return face.score >= fusion.minFaceScore && side >= fusion.minFaceSize
    }

    fun combine(
        body: GenderResult,
        face: GenderResult?,
    ): GenderResult {
        if (face == null || face.gender == Gender.UNKNOWN) return body
        if (body.gender == Gender.UNKNOWN) return if (face.confidence >= fusion.faceSure) face else GenderResult.UNKNOWN
        if (body.gender == face.gender) return if (face.confidence >= body.confidence) face else body
        if (face.confidence >= fusion.faceSure && body.confidence < fusion.bodySure) return face
        return GenderResult.UNKNOWN
    }

    /**
     * Light mode (decision 0055): the face answer with no body answer. An answer for [hideOn] counts as
     * it is, so it can only hide more. An answer for the other label needs the reveal line
     * ([HidePolicy.REVEAL_VOTE_CONFIDENCE], 0.92). Ahmed chose one such answer to show a person in light
     * mode (2026-12-20), because most people are seen in one capture only.
     */
    fun faceOnly(
        face: GenderResult?,
        hideOn: Gender?,
    ): GenderResult =
        when {
            face == null || face.gender == Gender.UNKNOWN -> GenderResult.UNKNOWN
            hideOn != null && face.gender == hideOn -> face
            face.confidence >= HidePolicy.REVEAL_VOTE_CONFIDENCE -> face
            else -> GenderResult.UNKNOWN
        }

    /**
     * Face first, stop early (decision 0043, amended): true when [face] gives [stopOn] at least `faceSure`
     * and at least the highest sensitivity. That answer hides the person for good, so the body head
     * need not run. A strong body answer for the other label would have made it no answer: skipping
     * the body can only hide more.
     */
    fun stopsEarly(
        face: GenderResult?,
        stopOn: Gender?,
    ): Boolean =
        face != null &&
            stopOn != null &&
            stopOn != Gender.UNKNOWN &&
            face.gender == stopOn &&
            face.confidence >= maxOf(fusion.faceSure, FilterSettings.MAX_HIDE_SENSITIVITY)
}

/** What [FaceAwareGenderClassifier] saw for one person, for debug logs. */
data class FaceAnswer(
    /** The best face in the person's search region, usable or not. */
    val face: FaceDetection?,
    /** The body head's answer; null when it did not run: the face answer stopped early, or light mode (0055). */
    val body: GenderResult?,
    /** The face model's answer; null when no usable face was found. */
    val faceGender: GenderResult?,
    val combined: GenderResult,
    /** True: a baby. False: a usable face that is not surely one. Null: no usable face, or no age head (decision 0062). */
    val baby: Boolean? = null,
    /** The age head's score for [face], for debug reports. */
    val babyScore: BabyScore? = null,
) {
    /** True when the body head did not run: a sure target face stopped early, or light mode ran the face path only. */
    val bodySkipped: Boolean get() = body == null
}

/**
 * The person classifier with the face path (decision 0043): the face answer first, when a usable face
 * is visible in the top of the person box, then the body answer, combined by [FaceBodyFusion]. A sure
 * face answer for the label that hides the person stops early: the body head does not run. Light mode
 * runs the face path alone ([classifyFaceOnly], decision 0055). A drop-in [GenderClassifier] for the shield.
 *
 * [close] closes the three parts. Not thread-safe: create, use and close it on one thread.
 */
class FaceAwareGenderClassifier(
    private val body: GenderClassifier,
    private val faces: FaceDetector,
    private val faceGender: FaceGenderClassifier,
    fusion: ModelSpec.Fusion,
) : GenderClassifier {
    private val rule = FaceBodyFusion(fusion)

    /** The last [classify] call's details. */
    var last: FaceAnswer? = null
        private set

    override fun classify(
        frame: PixelFrame,
        box: BoundingBox,
    ): GenderResult = classify(frame, box, null)

    override fun classify(
        frame: PixelFrame,
        box: BoundingBox,
        stopOn: Gender?,
    ): GenderResult {
        val face = faces.detect(frame, box)
        val faceResult = if (face != null && rule.usable(face, frame)) faceGender.classify(frame, face.box) else null
        val score = if (faceResult != null) faceGender.lastBaby else null
        val baby = isBaby(frame, box, face, score)
        if (faceResult != null && rule.stopsEarly(faceResult, stopOn)) {
            last = FaceAnswer(face, null, faceResult, faceResult, baby, score)
            return faceResult
        }
        val bodyResult = body.classify(frame, box)
        val combined = rule.combine(bodyResult, faceResult)
        last = FaceAnswer(face, bodyResult, faceResult, combined, baby, score)
        return combined
    }

    /**
     * Light mode (decision 0055): BlazeFace, then the face head on a usable face. The body head never
     * runs. A face answer for [hideOn] counts as it is; any other needs 0.92 ([FaceBodyFusion.faceOnly]).
     * No usable face gives [GenderResult.UNKNOWN]: no vote, so the person stays "not checked yet".
     */
    override fun classifyFaceOnly(
        frame: PixelFrame,
        box: BoundingBox,
        hideOn: Gender?,
    ): GenderResult {
        val face = faces.detect(frame, box)
        val faceResult = if (face != null && rule.usable(face, frame)) faceGender.classify(frame, face.box) else null
        val result = rule.faceOnly(faceResult, hideOn)
        val score = if (faceResult != null) faceGender.lastBaby else null
        last = FaceAnswer(face, null, faceResult, result, isBaby(frame, box, face, score), score)
        return result
    }

    /**
     * Decision 0062: true when the person in [box] is a baby (0-2). The age head must say so on three
     * views: the box as it is ([score]), then the box trimmed by each of [BABY_TRIMS], with the face
     * found again each time. Only a face that passed the first view costs the other two. Null without
     * an answer.
     *
     * The face must be the person's own. A mother who holds a baby can have the baby's face in her
     * box: so no other face may be in it, and the face must be near its top.
     */
    private fun isBaby(
        frame: PixelFrame,
        box: BoundingBox,
        face: FaceDetection?,
        score: BabyScore?,
    ): Boolean? {
        if (face == null || score == null) return null
        if (!score.isBaby || !face.alone || face.box.top - box.top > face.box.height * MAX_ABOVE_FACE) return false
        return BABY_TRIMS.all { trim ->
            val dx = box.width * trim
            val dy = box.height * trim
            val again = faces.detect(frame, BoundingBox(box.left + dx, box.top + dy, box.right - dx, box.bottom - dy))
            if (again == null || !again.alone || !rule.usable(again, frame)) return@all false
            faceGender.classify(frame, again.box)
            faceGender.lastBaby?.isBaby == true
        }
    }

    override fun close() {
        body.close()
        faces.close()
        faceGender.close()
    }

    private companion object {
        /** Shares cut from each side of the person box for the second and third view, as in the benchmark. */
        val BABY_TRIMS = floatArrayOf(0.05f, 0.10f)

        /** Most room above a baby's own face, in face heights. A face lower in the box is held in front of somebody. */
        const val MAX_ABOVE_FACE = 1f
    }
}
