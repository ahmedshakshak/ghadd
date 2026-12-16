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
    fun `closing closes every part`() {
        val body = FakeGenderClassifier()
        val faces = FakeFaceDetector()
        val faceGender = FakeFaceGenderClassifier()
        FaceAwareGenderClassifier(body, faces, faceGender, fusion).close()
        assertTrue(body.closed && faces.closed && faceGender.closed)
    }
}
