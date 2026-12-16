package com.ghadd.core.detection

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class FaceSpecTest {
    @Test
    fun `parses the face sections`() {
        val spec = ModelSpec.parse(modelsJsonWithFaces())
        assertTrue(spec.hasFacePath)
        assertNull(spec.faceProblem)
        val d = spec.faceDetector!!
        assertEquals(16, d.output.anchorCount)
        assertEquals(16, d.output.boxValues)
        assertEquals(listOf(0, 0, 0), d.resize!!.padColor)
        assertEquals(ModelSpec.Fusion(0.5f, 16f, 0.9f, 0.8f), spec.faceGender!!.fusion)
        assertEquals(0.25f, spec.faceGender!!.crop!!.expand)
        assertEquals(listOf("face_detector.tflite" to FACE_DETECTOR_SHA, "face_gender.tflite" to FACE_GENDER_SHA), spec.faceFiles)
        // The required files stay the same.
        assertEquals(listOf("yolo11n.tflite" to DETECTOR_SHA, "gender.tflite" to CLASSIFIER_SHA), spec.files)
    }

    @Test
    fun `missing face sections turn the face path off quietly`() {
        val spec = ModelSpec.parse(modelsJson())
        assertFalse(spec.hasFacePath)
        assertNull(spec.faceProblem)
        assertTrue(spec.faceFiles.isEmpty())
    }

    @Test
    fun `short and full range anchors give MediaPipe's counts`() {
        val short = listOf(ModelSpec.AnchorGroup(8, 2), ModelSpec.AnchorGroup(16, 6))
        val output = ModelSpec.FaceDetectorOutput("blazeface", listOf(1, 896, 16), listOf(1, 896, 1), short)
        assertEquals(896, output.anchorsFor(128))
        val full = output.copy(anchors = listOf(ModelSpec.AnchorGroup(4, 1)))
        assertEquals(2304, full.anchorsFor(192))
    }

    @Test
    fun `bad face sections turn only the face path off`() {
        val bad =
            listOf(
                modelsJson(faceDetector = faceDetectorJson()),
                modelsJson(faceGender = faceGenderJson()),
                modelsJsonWithFaces(faceDetector = faceDetectorJson(anchors = """[{"stride": 8, "perCell": 1}]""")),
                modelsJsonWithFaces(faceDetector = faceDetectorJson(scoresShape = "[1, 16, 2]")),
                modelsJsonWithFaces(faceDetector = faceDetectorJson(boxesShape = "[1, 16, 3]", scoresShape = "[1, 16, 1]")),
                modelsJsonWithFaces(faceDetector = faceDetectorJson(region = "box")),
                modelsJsonWithFaces(faceDetector = faceDetectorJson(padColor = "[0, 0]")),
                modelsJsonWithFaces(faceDetector = faceDetectorJson(file = "gender.tflite")),
                modelsJsonWithFaces(faceDetector = faceDetectorJson(sha = "abc")),
                modelsJsonWithFaces(faceGender = faceGenderJson(fusion = null)),
                modelsJsonWithFaces(
                    faceGender = faceGenderJson(fusion = """{"minFaceScore": 0.5, "minFaceSize": 16, "faceSure": 0.4, "bodySure": 0.8}"""),
                ),
                modelsJsonWithFaces(faceGender = faceGenderJson(expand = "1.5")),
                modelsJsonWithFaces(faceGender = faceGenderJson(file = "face_detector.tflite")),
                modelsJsonWithFaces(faceGender = "\"not an object\""),
            )
        for (json in bad) {
            val spec = ModelSpec.parse(json)
            assertFalse(json, spec.hasFacePath)
            assertTrue(json, spec.faceProblem!!.isNotEmpty())
            assertEquals(json, "yolo11n.tflite", spec.detector.file)
        }
    }

    @Test
    fun `a bad body section still rejects the whole file`() {
        val json =
            modelsJson(detector = detectorJson(shape = "[1, 4, 8400]"), faceDetector = faceDetectorJson(), faceGender = faceGenderJson())
        assertThrows(ModelSpecException::class.java) { ModelSpec.parse(json) }
        val badPad =
            modelsJson().replace(
                "\"layout\": \"NHWC\",",
                "\"layout\": \"NHWC\", \"resize\": {\"mode\": \"letterbox\", \"padColor\": [300, 0, 0]},",
            )
        assertThrows(ModelSpecException::class.java) { ModelSpec.parse(badPad) }
    }

    @Test
    fun `body models read their pad color`() {
        val json =
            modelsJson().replaceFirst(
                "\"layout\": \"NHWC\",",
                "\"layout\": \"NHWC\", \"resize\": {\"mode\": \"letterbox\", \"padColor\": [1, 2, 3]},",
            )
        val spec = ModelSpec.parse(json)
        assertEquals(listOf(1, 2, 3), spec.detector.resize!!.padColor)
        assertEquals(
            listOf(114, 114, 114),
            spec.genderClassifier.resize
                .padColorArray()
                .toList(),
        )
    }
}
