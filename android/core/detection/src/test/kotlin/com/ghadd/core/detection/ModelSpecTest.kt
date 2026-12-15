package com.ghadd.core.detection

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelSpecTest {
    @Test
    fun `parses an embedding classifier spec`() {
        val spec = ModelSpec.parse(modelsJson())
        assertEquals(1, spec.version)
        assertEquals("yolo11n.tflite", spec.detector.file)
        assertEquals(ModelSpec.InputType.FLOAT32, spec.detector.inputType)
        assertEquals(84, spec.detector.output.channels)
        assertEquals(8400, spec.detector.output.anchors)
        assertEquals(ModelSpec.Coordinates.NORMALIZED, spec.detector.output.coordinates)
        assertNull(spec.detector.quantization)
        assertEquals(ModelSpec.ClassifierFormat.EMBEDDING, spec.genderClassifier.output.format)
        assertEquals(3, spec.genderClassifier.outputSize)
        assertEquals(100f, spec.genderClassifier.effectiveLogitScale)
        assertEquals(listOf("yolo11n.tflite" to DETECTOR_SHA, "gender.tflite" to CLASSIFIER_SHA), spec.files)
    }

    @Test
    fun `parses a logits classifier and a quantized detector`() {
        val spec =
            ModelSpec.parse(
                modelsJson(
                    detector = detectorJson(inputType = "int8", quantization = """{"scale": 0.0039, "zeroPoint": -128}"""),
                    classifier = logitsClassifierJson(),
                ),
            )
        assertEquals(ModelSpec.Quantization(0.0039f, -128), spec.detector.quantization)
        assertEquals(listOf("female", "male"), spec.genderClassifier.output.labels)
        assertEquals(2, spec.genderClassifier.outputSize)
    }

    @Test
    fun `logit scale defaults to CLIP's value`() {
        val spec = ModelSpec.parse(modelsJson(classifier = embeddingClassifierJson(logitScale = null)))
        assertEquals(ModelSpec.DEFAULT_LOGIT_SCALE, spec.genderClassifier.effectiveLogitScale)
    }

    @Test
    fun `ignores unknown fields`() {
        val json = modelsJson().replaceFirst("{", """{"notes": "x",""")
        assertEquals(1, ModelSpec.parse(json).version)
    }

    @Test
    fun `rejects bad files`() {
        val bad =
            listOf(
                "not json",
                modelsJson(version = 2),
                modelsJson(detector = detectorJson(inputType = "int8")),
                modelsJson(detector = detectorJson(shape = "[1, 4, 8400]")),
                modelsJson(detector = detectorJson(shape = "[84, 8400]")),
                modelsJson(detector = detectorJson(personClass = 80)),
                modelsJson(detector = detectorJson(file = "../evil.tflite")),
                modelsJson(detector = detectorJson(file = "models.json")),
                modelsJson(detector = detectorJson(sha = "abc")),
                modelsJson(detector = detectorJson(file = "gender.tflite")),
                modelsJson(detector = detectorJson(coordinates = "percent")),
                modelsJson(classifier = embeddingClassifierJson(male = "[]")),
                modelsJson(classifier = embeddingClassifierJson(female = "[[1, 0]]")),
                modelsJson(classifier = embeddingClassifierJson(logitScale = "0")),
                modelsJson(classifier = logitsClassifierJson(labels = "[\"woman\", \"man\"]")),
                modelsJson(classifier = logitsClassifierJson(labels = "[\"female\", \"male\", \"male\"]")),
                modelsJson().replace("\"mean\": [0, 0, 0]", "\"mean\": [0, 0]"),
                modelsJson().replace("\"std\": [1, 1, 1]", "\"std\": [1, 0, 1]"),
                modelsJson().replace("\"NHWC\"", "\"NCHW\""),
            )
        for (json in bad) {
            val e = assertThrows(json, ModelSpecException::class.java) { ModelSpec.parse(json) }
            assertTrue(e.message!!.isNotEmpty())
        }
    }
}
