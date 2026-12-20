package com.ghadd.core.detection

import com.ghadd.core.detection.fake.FakeFaceDetector
import com.ghadd.core.detection.fake.FakeFaceGenderClassifier
import com.ghadd.core.detection.fake.FakeGenderClassifier
import com.ghadd.core.model.BoundingBox
import com.ghadd.core.model.Gender
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FaceBodyFusionTest {
    private val fusion = ModelSpec.Fusion(minFaceScore = 0.5f, minFaceSize = 16f, faceSure = 0.9f, bodySure = 0.8f)
    private val rule = FaceBodyFusion(fusion)

    private fun female(p: Float) = GenderResult(Gender.FEMALE, p)

    private fun male(p: Float) = GenderResult(Gender.MALE, p)

    @Test
    fun `combine follows the rule in ml faces combine`() {
        val unknown = GenderResult.UNKNOWN
        val cases =
            listOf(
                Triple(female(0.7f), null, female(0.7f)), // no usable face: body
                Triple(female(0.7f), unknown, female(0.7f)), // face model had no answer: body
                Triple(female(0.7f), female(0.95f), female(0.95f)), // agree: the surer
                Triple(male(0.7f), male(0.95f), male(0.95f)),
                Triple(male(0.97f), male(0.6f), male(0.97f)),
                Triple(female(0.7f), male(0.95f), male(0.95f)), // sure face, weak body: face
                Triple(male(0.7f), female(0.97f), female(0.97f)),
                Triple(female(0.85f), male(0.95f), unknown), // sure face, strong body: no answer
                Triple(female(0.6f), male(0.7f), unknown), // unsure face disagrees: no answer
                Triple(male(0.8f), female(0.99f), unknown), // body at exactly bodySure counts as strong
                Triple(unknown, female(0.95f), female(0.95f)), // no body answer: a sure face
                Triple(unknown, female(0.85f), unknown),
            )
        for ((body, face, expected) in cases) {
            assertEquals("$body + $face", expected, rule.combine(body, face))
        }
    }

    @Test
    fun `a usable face needs the score and the size in frame pixels`() {
        val frame = PixelFrame().apply { reset(100, 100, screenScale = 2f) }
        // 32 screen px is 16 frame px.
        assertTrue(rule.usable(FaceDetection(BoundingBox(0f, 0f, 32f, 40f), 0.5f), frame))
        assertFalse(rule.usable(FaceDetection(BoundingBox(0f, 0f, 30f, 40f), 0.9f), frame))
        assertFalse(rule.usable(FaceDetection(BoundingBox(0f, 0f, 40f, 40f), 0.49f), frame))
    }

    private val frame = PixelFrame().apply { reset(200, 400) }
    private val person = BoundingBox(10f, 10f, 110f, 310f)
    private val faceBox = BoundingBox(40f, 30f, 80f, 70f)

    @Test
    fun `no face gives the body answer and skips the face model`() {
        val faceGender = FakeFaceGenderClassifier { female(0.99f) }
        val faces = FakeFaceDetector { null }
        val classifier = FaceAwareGenderClassifier(FakeGenderClassifier { male(0.95f) }, faces, faceGender, fusion)
        assertEquals(male(0.95f), classifier.classify(frame, person))
        assertEquals(listOf(person), faces.searched)
        assertTrue(faceGender.classified.isEmpty())
        assertNull(classifier.last!!.face)
    }

    @Test
    fun `a small face is found but not used`() {
        val faceGender = FakeFaceGenderClassifier { female(0.99f) }
        val faces = FakeFaceDetector { FaceDetection(BoundingBox(40f, 30f, 50f, 40f), 0.9f) }
        val classifier = FaceAwareGenderClassifier(FakeGenderClassifier { male(0.95f) }, faces, faceGender, fusion)
        assertEquals(male(0.95f), classifier.classify(frame, person))
        assertTrue(faceGender.classified.isEmpty())
        assertNull(classifier.last!!.faceGender)
    }

    @Test
    fun `a usable face is classified and combined`() {
        val faceGender = FakeFaceGenderClassifier { female(0.97f) }
        val faces = FakeFaceDetector { FaceDetection(faceBox, 0.9f) }
        val classifier = FaceAwareGenderClassifier(FakeGenderClassifier { male(0.7f) }, faces, faceGender, fusion)
        assertEquals(female(0.97f), classifier.classify(frame, person))
        assertEquals(listOf(faceBox), faceGender.classified)
        val last = classifier.last!!
        assertEquals(male(0.7f), last.body)
        assertEquals(female(0.97f), last.faceGender)
        assertEquals(female(0.97f), last.combined)
    }

    @Test
    fun `only a sure face answer for the stop label stops early`() {
        assertTrue(rule.stopsEarly(female(0.9f), Gender.FEMALE))
        assertTrue(rule.stopsEarly(male(0.97f), Gender.MALE))
        assertFalse(rule.stopsEarly(female(0.89f), Gender.FEMALE)) // not sure
        assertFalse(rule.stopsEarly(male(0.99f), Gender.FEMALE)) // the other label
        assertFalse(rule.stopsEarly(female(0.99f), null)) // no stop label
        assertFalse(rule.stopsEarly(null, Gender.FEMALE)) // no usable face
        assertFalse(rule.stopsEarly(GenderResult.UNKNOWN, Gender.UNKNOWN))
        // A face answer that stops early always hides for good: it is at least the highest sensitivity.
        val lowFaceSure = FaceBodyFusion(fusion.copy(faceSure = 0.8f))
        assertFalse(lowFaceSure.stopsEarly(female(0.85f), Gender.FEMALE))
        assertTrue(lowFaceSure.stopsEarly(female(0.9f), Gender.FEMALE))
    }

    @Test
    fun `a sure face answer for the stop label skips the body head`() {
        val body = FakeGenderClassifier { male(0.99f) }
        val faces = FakeFaceDetector { FaceDetection(faceBox, 0.9f) }
        val classifier = FaceAwareGenderClassifier(body, faces, FakeFaceGenderClassifier { female(0.97f) }, fusion)
        assertEquals(female(0.97f), classifier.classify(frame, person, Gender.FEMALE))
        assertTrue(body.classified.isEmpty())
        val last = classifier.last!!
        assertTrue(last.bodySkipped)
        assertNull(last.body)
        assertEquals(female(0.97f), last.combined)
        // Without a stop label both heads run, and a strong body for the other label is a conflict.
        assertEquals(GenderResult.UNKNOWN, classifier.classify(frame, person))
        assertEquals(listOf(person), body.classified)
        assertFalse(classifier.last!!.bodySkipped)
    }

    @Test
    fun `a face answer that does not stop early runs the body head as before`() {
        val body = FakeGenderClassifier { male(0.7f) }
        val faceGender = FakeFaceGenderClassifier { female(0.85f) }
        val classifier = FaceAwareGenderClassifier(body, FakeFaceDetector { FaceDetection(faceBox, 0.9f) }, faceGender, fusion)
        assertEquals(GenderResult.UNKNOWN, classifier.classify(frame, person, Gender.FEMALE))
        faceGender.answer = { male(0.97f) }
        assertEquals(male(0.97f), classifier.classify(frame, person, Gender.FEMALE))
        assertEquals(2, body.classified.size)
        assertEquals(male(0.7f), classifier.last!!.body)
    }

    /** Decision 0055: light mode runs the face path only. */
    @Test
    fun `light mode never runs the body head and counts a hiding face answer as it is`() {
        val body = FakeGenderClassifier { male(0.99f) }
        val faceGender = FakeFaceGenderClassifier { female(0.75f) }
        val classifier = FaceAwareGenderClassifier(body, FakeFaceDetector { FaceDetection(faceBox, 0.9f) }, faceGender, fusion)
        // Below faceSure, a face answer for the hidden label still counts: it can only hide more.
        assertEquals(female(0.75f), classifier.classifyFaceOnly(frame, person, Gender.FEMALE))
        faceGender.answer = { male(0.97f) }
        assertEquals(male(0.97f), classifier.classifyFaceOnly(frame, person, Gender.FEMALE))
        assertTrue(body.classified.isEmpty())
        val last = classifier.last!!
        assertTrue(last.bodySkipped)
        assertEquals(male(0.97f), last.faceGender)
        assertEquals(male(0.97f), last.combined)
    }

    /** Decision 0055: a face alone reveals no more easily than in normal mode. */
    @Test
    fun `light mode needs the reveal line for a face answer that would reveal`() {
        // The reveal line is 0.92 (HidePolicy.REVEAL_VOTE_CONFIDENCE), whatever faceSure is.
        val faceGender = FakeFaceGenderClassifier { male(0.91f) }
        val faces = FakeFaceDetector { FaceDetection(faceBox, 0.9f) }
        val classifier = FaceAwareGenderClassifier(FakeGenderClassifier(), faces, faceGender, fusion)
        assertEquals(GenderResult.UNKNOWN, classifier.classifyFaceOnly(frame, person, Gender.FEMALE))
        assertEquals(male(0.91f), classifier.last!!.faceGender)
        faceGender.answer = { male(0.92f) }
        assertEquals(male(0.92f), classifier.classifyFaceOnly(frame, person, Gender.FEMALE))
        // Target men: a woman's face below the line gives no answer; a man's face counts as it is.
        faceGender.answer = { female(0.85f) }
        assertEquals(GenderResult.UNKNOWN, classifier.classifyFaceOnly(frame, person, Gender.MALE))
        faceGender.answer = { male(0.6f) }
        assertEquals(male(0.6f), classifier.classifyFaceOnly(frame, person, Gender.MALE))
    }

    @Test
    fun `light mode with no usable face gives no answer and no body run`() {
        val body = FakeGenderClassifier { female(0.99f) }
        val faces = FakeFaceDetector { null }
        val faceGender = FakeFaceGenderClassifier { female(0.99f) }
        val classifier = FaceAwareGenderClassifier(body, faces, faceGender, fusion)
        assertEquals(GenderResult.UNKNOWN, classifier.classifyFaceOnly(frame, person))
        // A face too small to use counts as no face.
        faces.answer = { FaceDetection(BoundingBox(200f, 220f, 210f, 230f), 0.9f) }
        assertEquals(GenderResult.UNKNOWN, classifier.classifyFaceOnly(frame, person))
        assertTrue(body.classified.isEmpty())
        assertTrue(faceGender.classified.isEmpty())
        assertEquals(2, faces.searched.size)
        assertNull(classifier.last!!.faceGender)
        assertTrue(classifier.last!!.bodySkipped)
    }

    @Test
    fun `a classifier without a face path classifies the body in light mode`() {
        val body = FakeGenderClassifier { female(0.8f) }
        assertEquals(female(0.8f), body.classifyFaceOnly(frame, person))
        assertEquals(listOf(person), body.classified)
    }

    @Test
    fun `closing closes every part`() {
        val body = FakeGenderClassifier()
        val faces = FakeFaceDetector()
        val faceGender = FakeFaceGenderClassifier()
        FaceAwareGenderClassifier(body, faces, faceGender, fusion).close()
        assertTrue(body.closed && faces.closed && faceGender.closed)
    }
}
