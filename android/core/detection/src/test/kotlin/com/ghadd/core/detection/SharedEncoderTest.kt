package com.ghadd.core.detection

import com.ghadd.core.model.Gender
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.exp

class SharedEncoderTest {
    @Test
    fun `body and face heads may share one encoder file`() {
        val spec = ModelSpec.parse(sharedEncoderModelsJson())
        assertTrue(spec.hasFacePath)
        assertTrue(spec.faceSharesEncoder)
        assertEquals(spec.genderClassifier.file, spec.faceGender!!.file)
        // Only the face detector is an extra file.
        assertEquals(listOf("face_detector.tflite" to FACE_DETECTOR_SHA), spec.faceFiles)
    }

    @Test
    fun `a face head that describes the shared file differently turns the face path off`() {
        val face = headClassifierJson(weights = "[-2, 2, 0]", face = true, mean = "[0, 0, 0]")
        val spec = ModelSpec.parse(sharedEncoderModelsJson(face))
        assertFalse(spec.hasFacePath)
        assertTrue(spec.faceProblem!!.contains("describes it differently"))
    }

    @Test
    fun `a body head with the wrong size rejects the file`() {
        val json = modelsJson(classifier = headClassifierJson(weights = "[1, 2]"))
        assertThrows(ModelSpecException::class.java) { ModelSpec.parse(json) }
    }

    @Test
    fun `the linear head comes before the prompts`() {
        val spec = ModelSpec.parse(sharedEncoderModelsJson())
        // Body head: sigmoid((e . [1, -1, 0]) / |e| + 0.5).
        val body = GenderHead(spec.genderClassifier).decode(floatArrayOf(3f, 0f, 4f))
        val expected = 1f / (1f + exp(-(3f / 5f + 0.5f)))
        assertEquals(Gender.FEMALE, body.gender)
        assertEquals(expected, body.confidence, 1e-6f)
        // Face head on the same embedding: sigmoid(-6 / 5) is male.
        val face = GenderHead(spec.faceGender!!).decode(floatArrayOf(3f, 0f, 4f))
        assertEquals(Gender.MALE, face.gender)
        assertEquals(1f - 1f / (1f + exp(6f / 5f)), face.confidence, 1e-6f)
    }

    @Test
    fun `a zero embedding has no answer`() {
        val spec = ModelSpec.parse(sharedEncoderModelsJson())
        assertEquals(GenderResult.UNKNOWN, GenderHead(spec.genderClassifier).decode(FloatArray(3)))
    }
}
