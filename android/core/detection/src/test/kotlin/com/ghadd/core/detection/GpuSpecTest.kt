package com.ghadd.core.detection

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Decision 0057: the optional `gpu` section of models.json. */
class GpuSpecTest {
    @Test
    fun `parses the gpu section with its own heads and fusion`() {
        val spec = ModelSpec.parse(gpuModelsJson())
        val gpu = spec.gpu!!
        assertNull(spec.gpuProblem)
        assertEquals(GPU_FILE, gpu.file)
        assertEquals(GPU_SHA, gpu.sha256)
        assertEquals(GPU_FILE, gpu.faceGender.file)
        assertEquals(ModelSpec.Head(listOf(3f, -3f, 0f), 0.1f), gpu.genderClassifier.head)
        assertEquals(ModelSpec.Head(listOf(-4f, 4f, 0f), 0.2f), gpu.faceGender.head)
        assertEquals(ModelSpec.Fusion(0.6f, 32f, 0.97f, 0.85f), gpu.faceGender.fusion)
        // The default pair does not change.
        assertEquals(ModelSpec.Head(listOf(1f, -1f, 0f), 0.5f), spec.genderClassifier.head)
        assertEquals(ModelSpec.Fusion(0.5f, 24f, 0.9f, 0.8f), spec.faceGender!!.fusion)
        assertEquals(listOf("yolo11n.tflite" to DETECTOR_SHA, "gender.tflite" to CLASSIFIER_SHA), spec.files)
        assertEquals(listOf("face_detector.tflite" to FACE_DETECTOR_SHA), spec.faceFiles)
    }

    @Test
    fun `a models json without gpu is normal`() {
        val spec = ModelSpec.parse(sharedEncoderModelsJson())
        assertNull(spec.gpu)
        assertNull(spec.gpuProblem)
        assertTrue(spec.hasFacePath)
    }

    @Test
    fun `the gpu section works without a face path`() {
        val spec = ModelSpec.parse(modelsJson(classifier = headClassifierJson(), gpu = gpuJson()))
        assertNotNull(spec.gpu)
        assertTrue(!spec.hasFacePath)
    }

    @Test
    fun `a bad gpu section drops only the gpu model`() {
        val body = headClassifierJson(file = GPU_FILE, sha = GPU_SHA)
        val bad =
            listOf(
                gpuModelsJson(gpu = "\"not an object\""),
                gpuModelsJson(gpu = "{}"),
                // Both entries are needed.
                gpuModelsJson(gpu = gpuJson(faceGender = null)),
                // The face head needs its own fusion.
                gpuModelsJson(gpu = gpuJson(faceGender = headClassifierJson(file = GPU_FILE, sha = GPU_SHA, face = true, fusion = null))),
                gpuModelsJson(gpu = gpuJson(sha = "abc")),
                // The two entries must name one file, described the same way.
                gpuModelsJson(gpu = gpuJson(faceGender = headClassifierJson(file = "other.tflite", sha = GPU_SHA, face = true))),
                gpuModelsJson(gpu = gpuJson(faceGender = headClassifierJson(file = GPU_FILE, sha = FACE_GENDER_SHA, face = true))),
                gpuModelsJson(
                    gpu = gpuJson(faceGender = headClassifierJson(file = GPU_FILE, sha = GPU_SHA, face = true, mean = "[0, 0, 0]")),
                ),
                // Never the default encoder or another model's file.
                gpuModelsJson(
                    gpu =
                        gpuJson(
                            genderClassifier = headClassifierJson(),
                            faceGender = headClassifierJson(face = true),
                        ),
                ),
                gpuModelsJson(
                    gpu =
                        gpuJson(
                            genderClassifier = headClassifierJson(file = "face_detector.tflite", sha = FACE_DETECTOR_SHA),
                            faceGender = headClassifierJson(file = "face_detector.tflite", sha = FACE_DETECTOR_SHA, face = true),
                        ),
                ),
                // The graphics chip takes float input.
                gpuModelsJson(
                    gpu =
                        gpuJson(
                            genderClassifier = headClassifierJson(file = GPU_FILE, sha = GPU_SHA, inputType = "uint8"),
                            faceGender = headClassifierJson(file = GPU_FILE, sha = GPU_SHA, face = true, inputType = "uint8"),
                        ),
                ),
                gpuModelsJson(gpu = gpuJson(genderClassifier = body.replace("\"dim\": 3", "\"dim\": 4"))),
            )
        for (json in bad) {
            val spec = ModelSpec.parse(json)
            assertNull(json, spec.gpu)
            assertTrue(json, spec.gpuProblem!!.isNotEmpty())
            // The rest stays usable, with its face path.
            assertEquals(json, "gender.tflite", spec.genderClassifier.file)
            assertTrue(json, spec.hasFacePath)
            assertNull(json, spec.faceProblem)
        }
    }

    @Test
    fun `turning the face path off keeps the gpu section`() {
        val spec = ModelSpec.parse(gpuModelsJson()).withoutFaces("face_detector.tflite is absent")
        assertNotNull(spec.gpu)
        assertTrue(!spec.hasFacePath)
    }
}
