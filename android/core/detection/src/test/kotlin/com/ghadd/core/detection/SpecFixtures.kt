package com.ghadd.core.detection

const val DETECTOR_SHA = "1111111111111111111111111111111111111111111111111111111111111111"
const val CLASSIFIER_SHA = "2222222222222222222222222222222222222222222222222222222222222222"
const val FACE_DETECTOR_SHA = "3333333333333333333333333333333333333333333333333333333333333333"
const val FACE_GENDER_SHA = "4444444444444444444444444444444444444444444444444444444444444444"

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

/** A 16 px BlazeFace-style detector with one stride-4 anchor group: 16 anchors. */
fun faceDetectorJson(
    file: String = "face_detector.tflite",
    sha: String = FACE_DETECTOR_SHA,
    anchors: String = """[{"stride": 4, "perCell": 1}]""",
    boxesShape: String = "[1, 16, 16]",
    scoresShape: String = "[1, 16, 1]",
    region: String = "topSquare",
    padColor: String = "[0, 0, 0]",
): String =
    """
    {
      "name": "blazeface-short-range", "file": "$file", "sha256": "$sha", "license": "Apache-2.0", "source": "https://example.com/f.tflite",
      "inputSize": 16, "inputType": "float32", "layout": "NHWC",
      "resize": {"mode": "letterbox", "padColor": $padColor},
      "normalize": {"mean": [0.5, 0.5, 0.5], "std": [0.5, 0.5, 0.5]},
      "region": {"mode": "$region"},
      "output": {"format": "blazeface", "boxesShape": $boxesShape, "scoresShape": $scoresShape, "anchors": $anchors, "anchorOffset": 0.5},
      "scoreThreshold": 0.5, "iouThreshold": 0.3
    }
    """.trimIndent()

fun faceGenderJson(
    file: String = "face_gender.tflite",
    sha: String = FACE_GENDER_SHA,
    fusion: String? = """{"minFaceScore": 0.5, "minFaceSize": 16, "faceSure": 0.9, "bodySure": 0.8}""",
    expand: String = "0.25",
): String =
    """
    {
      "name": "tinyclip-vit-8m-16-face", "file": "$file", "sha256": "$sha", "license": "MIT", "source": "x",
      "inputSize": 8, "inputType": "float32", "layout": "NHWC",
      "resize": {"mode": "letterbox", "padColor": [114, 114, 114]},
      "normalize": {"mean": [0.5, 0.5, 0.5], "std": [0.25, 0.25, 0.25]},
      "crop": {"expand": $expand},
      "output": {"format": "logits", "labels": ["female", "male"]}
      ${fusion?.let { ", \"fusion\": $it" } ?: ""}
    }
    """.trimIndent()

fun modelsJson(
    detector: String = detectorJson(),
    classifier: String = embeddingClassifierJson(),
    version: Int = 1,
    faceDetector: String? = null,
    faceGender: String? = null,
): String =
    buildString {
        append("""{"version": $version, "detector": $detector, "genderClassifier": $classifier""")
        faceDetector?.let { append(""", "faceDetector": $it""") }
        faceGender?.let { append(""", "faceGender": $it""") }
        append("}")
    }

fun modelsJsonWithFaces(
    faceDetector: String = faceDetectorJson(),
    faceGender: String = faceGenderJson(),
): String = modelsJson(faceDetector = faceDetector, faceGender = faceGender)

/** An encoder with a linear head in models.json (decision 0043). Body and face versions share the file. */
fun headClassifierJson(
    weights: String = "[1, -1, 0]",
    bias: String = "0.5",
    file: String = "gender.tflite",
    sha: String = CLASSIFIER_SHA,
    mean: String = "[0.48, 0.46, 0.41]",
    face: Boolean = false,
): String =
    """
    {
      "file": "$file", "sha256": "$sha", "license": "MIT", "source": "x",
      "inputSize": 224, "inputType": "float32", "layout": "NHWC",
      "resize": {"mode": "letterbox", "padColor": [114, 114, 114]},
      "normalize": {"mean": $mean, "std": [0.27, 0.26, 0.28]},
      "output": {"format": "embedding", "dim": 3},
      "head": {"weights": $weights, "bias": $bias}
      ${if (face) """, "crop": {"expand": 0.25}, "fusion": {"minFaceScore": 0.5, "minFaceSize": 24, "faceSure": 0.9, "bodySure": 0.8}""" else ""}
    }
    """.trimIndent()

fun sharedEncoderModelsJson(faceGender: String = headClassifierJson(weights = "[-2, 2, 0]", bias = "0", face = true)): String =
    modelsJson(classifier = headClassifierJson(), faceDetector = faceDetectorJson(), faceGender = faceGender)
