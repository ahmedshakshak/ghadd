package com.ghadd.feature.shield

import com.ghadd.core.detection.Detection
import com.ghadd.core.detection.FaceAwareGenderClassifier
import com.ghadd.core.detection.FaceDetection
import com.ghadd.core.detection.GenderResult
import com.ghadd.core.detection.ModelSpec
import com.ghadd.core.detection.PixelFrame
import com.ghadd.core.detection.fake.FakeFaceDetector
import com.ghadd.core.detection.fake.FakeFaceGenderClassifier
import com.ghadd.core.detection.fake.FakeGenderClassifier
import com.ghadd.core.detection.fake.FakePersonDetector
import com.ghadd.core.model.BoundingBox
import com.ghadd.core.model.Gender
import com.ghadd.core.model.GenderTarget
import com.ghadd.core.policy.AnswerSource
import com.ghadd.core.policy.HideRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Decision 0043, amended: face first, stop early. A sure face answer for the target skips the body head. */
class FaceFirstTest {
    private val person = BoundingBox(100f, 200f, 400f, 900f)
    private val faceBox = BoundingBox(200f, 220f, 300f, 320f)
    private val frame = PixelFrame().apply { reset(540, 1200, screenScale = 2f) }

    /** The shipped values (models.json `faceGender.fusion`). */
    private val fusion = ModelSpec.Fusion(minFaceScore = 0.5f, minFaceSize = 24f, faceSure = 0.95f, bodySure = 0.9f)
    private val body = FakeGenderClassifier()
    private val faces = FakeFaceDetector { FaceDetection(faceBox, 0.95f) }
    private val face = FakeFaceGenderClassifier()
    private val analyzer =
        FrameAnalyzer(FakePersonDetector(listOf(Detection(person, 0.9f))), FaceAwareGenderClassifier(body, faces, face, fusion))

    private fun analyze(target: GenderTarget): FrameAnalysis =
        analyzer.analyze(
            frame,
            AnalysisRequest(target, hideAllPeople = false, style = HideStyle.COVER, epoch = 1, hideThreshold = 0.6f, record = true),
        )

    private fun male(p: Float) = GenderResult(Gender.MALE, p)

    private fun female(p: Float) = GenderResult(Gender.FEMALE, p)

    private fun answers(
        bodyAnswer: GenderResult,
        faceAnswer: GenderResult,
    ) {
        body.answer = { bodyAnswer }
        face.answer = { faceAnswer }
    }

    private val FrameAnalysis.track: TrackLog get() = tracks.single()

    @Test
    fun `target Women and a sure female face skip the body head and hide for good`() {
        // A strong male body would have made it a conflict, so no answer. The face alone now hides: over-hiding only.
        answers(male(0.99f), female(0.97f))
        val analysis = analyze(GenderTarget.WOMEN)
        assertTrue(body.classified.isEmpty())
        assertEquals(1, face.classified.size)
        assertEquals(1, analysis.hidden.size)
        assertEquals(HideRule.TARGET_VOTE, analysis.track.rule)
        val answer = analysis.track.answer!!
        assertEquals(female(0.97f), answer.result)
        assertEquals(AnswerSource.FACE, answer.source)
        assertTrue(answer.bodySkipped)
        assertTrue(answer.facePath)
        assertNull(answer.body)
    }

    @Test
    fun `a female face below faceSure runs the body head`() {
        answers(female(0.8f), female(0.9f))
        val analysis = analyze(GenderTarget.WOMEN)
        assertEquals(1, body.classified.size)
        assertFalse(analysis.track.answer!!.bodySkipped)
        assertEquals(female(0.8f), analysis.track.answer!!.body)
        assertEquals(HideRule.TARGET_VOTE, analysis.track.rule)
    }

    @Test
    fun `a sure male face runs the body head and agreeing heads works as before`() {
        answers(male(0.95f), male(0.98f))
        val analysis = analyze(GenderTarget.WOMEN)
        assertEquals(1, body.classified.size)
        assertTrue(analysis.hidden.isEmpty())
        assertEquals(HideRule.AGREEING_HEADS, analysis.track.rule)
        assertEquals(listOf("1 F0 M1@98 both M@95"), analysis.shown)
    }

    @Test
    fun `no face gives the body answer alone`() {
        faces.answer = { null }
        answers(female(0.8f), female(0.99f))
        val analysis = analyze(GenderTarget.WOMEN)
        assertEquals(1, body.classified.size)
        assertTrue(face.classified.isEmpty())
        val answer = analysis.track.answer!!
        assertEquals(female(0.8f), answer.result)
        assertEquals(AnswerSource.BODY, answer.source)
        assertFalse(answer.bodySkipped)
    }

    @Test
    fun `target Men is the mirror image`() {
        answers(female(0.99f), male(0.97f))
        val men = analyze(GenderTarget.MEN)
        assertTrue(body.classified.isEmpty())
        assertEquals(HideRule.TARGET_VOTE, men.track.rule)
        assertTrue(men.track.answer!!.bodySkipped)
    }

    @Test
    fun `target Men and a sure female face run the body head and agreeing heads works`() {
        answers(female(0.95f), female(0.98f))
        val men = analyze(GenderTarget.MEN)
        assertEquals(1, body.classified.size)
        assertTrue(men.hidden.isEmpty())
        assertEquals(HideRule.AGREEING_HEADS, men.track.rule)
    }

    @Test
    fun `all people classify no one`() {
        answers(male(0.99f), female(0.97f))
        val all = analyze(GenderTarget.BOTH)
        assertTrue(body.classified.isEmpty())
        assertTrue(faces.searched.isEmpty())
        assertTrue(face.classified.isEmpty())
        assertEquals(HideRule.ALL_PEOPLE, all.track.rule)
        assertNull(all.track.answer)
    }
}
