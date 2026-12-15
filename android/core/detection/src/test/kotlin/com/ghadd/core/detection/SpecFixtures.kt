package com.ghadd.core.detection

const val DETECTOR_SHA = "1111111111111111111111111111111111111111111111111111111111111111"
const val CLASSIFIER_SHA = "2222222222222222222222222222222222222222222222222222222222222222"

fun detectorJson(
    inputType: String = "float32",
    quantization: String? = null,
    shape: String = "[1, 84, 8400]",
    coordinates: String = "normalized",
    personClass: Int = 0,
    file: String = "yolo11n.tflite",
    sha: String = DETECTOR_SHA,
): String =
    """
    {
      "file": "$file", "sha256": "$sha", "license": "AGPL-3.0", "source": "ultralytics/yolo11n",
      "inputSize": 640, "inputType": "$inputType", "layout": "NHWC",
      "normalize": {"mean": [0, 0, 0], "std": [1, 1, 1]},
      ${quantization?.let { "\"quantization\": $it," } ?: ""}
      "output": {"format": "yolo", "shape": $shape, "personClass": $personClass, "boxFormat": "cxcywh", "coordinates": "$coordinates"},
      "scoreThreshold": 0.25, "iouThreshold": 0.45
    }
    """.trimIndent()

fun embeddingClassifierJson(
    file: String = "gender.tflite",
    sha: String = CLASSIFIER_SHA,
    dim: Int = 3,
    female: String = "[[1, 0, 0], [1, 0.1, 0]]",
    male: String = "[[0, 1, 0]]",
    logitScale: String? = "100",
): String =
    """
    {
      "file": "$file", "sha256": "$sha", "license": "Apache-2.0", "source": "apple/mobileclip-s0",
      "inputSize": 256, "inputType": "float32", "layout": "NHWC",
      "normalize": {"mean": [0.48, 0.46, 0.41], "std": [0.27, 0.26, 0.28]},
      "output": {"format": "embedding", "dim": $dim},
      "prompts": {"female": $female, "male": $male}
      ${logitScale?.let { ", \"logitScale\": $it" } ?: ""}
    }
    """.trimIndent()

fun logitsClassifierJson(labels: String = "[\"female\", \"male\"]"): String =
    """
    {
      "file": "gender.tflite", "sha256": "$CLASSIFIER_SHA", "license": "Apache-2.0", "source": "x",
      "inputSize": 224, "inputType": "uint8", "layout": "NHWC",
      "normalize": {"mean": [0, 0, 0], "std": [1, 1, 1]},
      "output": {"format": "logits", "labels": $labels}
    }
    """.trimIndent()

fun modelsJson(
    detector: String = detectorJson(),
    classifier: String = embeddingClassifierJson(),
    version: Int = 1,
): String = """{"version": $version, "detector": $detector, "genderClassifier": $classifier}"""
