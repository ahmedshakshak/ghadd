package com.ghadd.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** About credits follow the shipped `models.json` and `NOTICE.txt` (item 12). */
class ModelCreditsTest {
    private val models =
        """
        {"version": 1,
         "detector": {"name": "yolo11n", "file": "detector.tflite", "license": "AGPL-3.0", "source": "https://example.com/yolo11n.pt"},
         "genderClassifier": {"name": "tinyclip-vit-39m-16", "file": "gender.tflite", "license": "MIT", "source": "https://example.com/tinyclip"},
         "faceDetector": {"name": "blazeface-short-range", "file": "face_detector.tflite", "license": "Apache-2.0", "source": "https://example.com/blazeface"},
         "faceGender": {"name": "tinyclip-vit-39m-16-face", "file": "gender.tflite", "license": "MIT", "source": "https://example.com/tinyclip"}}
        """.trimIndent()

    private val notice =
        """
        Ghadd detection models

        detector.tflite: Ultralytics YOLO11n, exported to LiteRT.
          License: AGPL-3.0.

        gender.tflite: TinyCLIP ViT-39M/16 image encoder, exported to LiteRT.
          License: MIT.
        """.trimIndent()

    @Test
    fun `credits detector, face detector and the shared encoder once`() {
        val credits = ModelCredits.parse(models, notice)
        assertEquals(
            listOf(ModelRole.PERSON_DETECTOR, ModelRole.FACE_DETECTOR, ModelRole.GENDER_ENCODER),
            credits.map { it.role },
        )
        assertEquals(
            ModelCredit(ModelRole.PERSON_DETECTOR, "Ultralytics YOLO11n", "AGPL-3.0", "https://example.com/yolo11n.pt"),
            credits[0],
        )
        assertEquals("TinyCLIP ViT-39M/16", credits[2].name)
        assertEquals("MIT", credits[2].license)
        assertTrue(credits.none { it.name.contains("8M") })
    }

    @Test
    fun `falls back to the models json name when the notice does not describe a file`() {
        val credits = ModelCredits.parse(models, notice = null)
        assertEquals(listOf("yolo11n", "blazeface-short-range", "tinyclip-vit-39m-16"), credits.map { it.name })
    }

    @Test
    fun `credits a face encoder in its own file`() {
        val split = models.replace("tinyclip-vit-39m-16-face\", \"file\": \"gender.tflite", "face-enc\", \"file\": \"face_gender.tflite")
        val credits = ModelCredits.parse(split, null)
        assertEquals(ModelRole.FACE_ENCODER, credits.last().role)
        assertEquals("face-enc", credits.last().name)
    }

    @Test
    fun `no models or broken json give no credits`() {
        assertTrue(ModelCredits.parse(null, notice).isEmpty())
        assertTrue(ModelCredits.parse("not json", notice).isEmpty())
    }
}
