package com.ghadd.core.detection

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

class ModelSpecException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/**
 * `models.json`: which model files to load and how to feed and read them.
 *
 * The authoritative format will live in `docs/architecture/model-format.md`. Until then this class
 * is the whole schema, so a renamed field is a one-line change here.
 *
 * Pixel values are first scaled to 0..1, then normalized per channel: `(v / 255 - mean) / std`.
 * - `float32` input takes the normalized value.
 * - `int8` input takes `round(normalized / scale + zeroPoint)`; [Quantization] is required.
 * - `uint8` input takes the raw pixel 0..255, or the quantized value when [Quantization] is set.
 */
@Serializable
data class ModelSpec(
    val version: Int,
    val detector: Detector,
    val genderClassifier: Classifier,
) {
    @Serializable
    enum class InputType {
        @SerialName("float32")
        FLOAT32,

        @SerialName("uint8")
        UINT8,

        @SerialName("int8")
        INT8,
    }

    @Serializable
    data class Normalize(
        val mean: List<Float>,
        val std: List<Float>,
    )

    @Serializable
    data class Quantization(
        val scale: Float,
        val zeroPoint: Int,
    )

    /** Ultralytics YOLO export: `[1, 4 + classes, anchors]`, boxes first, then one score per class. */
    @Serializable
    data class DetectorOutput(
        val format: String = "yolo",
        val shape: List<Int>,
        val personClass: Int = 0,
        val boxFormat: String = "cxcywh",
        val coordinates: Coordinates,
    ) {
        val channels: Int get() = shape[1]
        val anchors: Int get() = shape[2]
    }

    @Serializable
    enum class Coordinates {
        /** 0..1 of the model input side. */
        @SerialName("normalized")
        NORMALIZED,

        /** Model input pixels. */
        @SerialName("pixels")
        PIXELS,
    }

    @Serializable
    data class Detector(
        val file: String,
        val sha256: String,
        val license: String,
        val source: String,
        val inputSize: Int,
        val inputType: InputType,
        val layout: String = "NHWC",
        val normalize: Normalize,
        val quantization: Quantization? = null,
        val output: DetectorOutput,
        val scoreThreshold: Float,
        val iouThreshold: Float,
    )

    @Serializable
    enum class ClassifierFormat {
        /** An image embedding, compared with prompt embeddings (zero-shot, CLIP style). */
        @SerialName("embedding")
        EMBEDDING,

        /** One logit per label. */
        @SerialName("logits")
        LOGITS,
    }

    @Serializable
    data class ClassifierOutput(
        val format: ClassifierFormat,
        val dim: Int? = null,
        val labels: List<String>? = null,
    )

    /** Text embeddings per class. Each class's prompts are averaged. */
    @Serializable
    data class Prompts(
        val female: List<List<Float>>,
        val male: List<List<Float>>,
    )

    @Serializable
    data class Classifier(
        val file: String,
        val sha256: String,
        val license: String,
        val source: String,
        val inputSize: Int,
        val inputType: InputType,
        val layout: String = "NHWC",
        val normalize: Normalize,
        val quantization: Quantization? = null,
        val output: ClassifierOutput,
        val prompts: Prompts? = null,
        /** Multiplies cosine similarities before the softmax. CLIP's learned value is about 100. */
        val logitScale: Float? = null,
    ) {
        val effectiveLogitScale: Float get() = logitScale ?: DEFAULT_LOGIT_SCALE

        /** Floats in one output: the embedding size or the label count. */
        val outputSize: Int
            get() =
                when (output.format) {
                    ClassifierFormat.EMBEDDING -> output.dim ?: 0
                    ClassifierFormat.LOGITS -> output.labels?.size ?: 0
                }
    }

    /** File names of both models. */
    val files: List<Pair<String, String>> get() = listOf(detector.file to detector.sha256, genderClassifier.file to genderClassifier.sha256)

    companion object {
        const val SUPPORTED_VERSION = 1
        const val FILE_NAME = "models.json"
        const val DEFAULT_LOGIT_SCALE = 100f

        private val json = Json { ignoreUnknownKeys = true }
        private val fileName = Regex("[A-Za-z0-9._-]+")
        private val hex64 = Regex("[0-9a-fA-F]{64}")

        /** Parses and validates [text]. Throws [ModelSpecException]. */
        fun parse(text: String): ModelSpec {
            val spec =
                try {
                    json.decodeFromString(serializer(), text)
                } catch (e: SerializationException) {
                    throw ModelSpecException("malformed models.json: ${e.message}", e)
                } catch (e: IllegalArgumentException) {
                    throw ModelSpecException("malformed models.json: ${e.message}", e)
                }
            spec.validate()
            return spec
        }
    }

    fun validate() {
        check(version == SUPPORTED_VERSION) { "unsupported models.json version $version" }
        validateCommon("detector", detector.file, detector.sha256, detector.inputSize, detector.layout, detector.normalize)
        validateInput("detector", detector.inputType, detector.quantization)
        val out = detector.output
        check(out.format == "yolo") { "detector.output.format must be yolo" }
        check(out.boxFormat == "cxcywh") { "detector.output.boxFormat must be cxcywh" }
        check(out.shape.size == 3 && out.shape[0] == 1) { "detector.output.shape must be [1, 4 + classes, anchors]" }
        check(out.channels >= 5 && out.anchors >= 1) { "detector.output.shape is too small" }
        check(out.personClass in 0 until out.channels - 4) { "detector.output.personClass out of range" }
        check(detector.scoreThreshold > 0f && detector.scoreThreshold < 1f) { "detector.scoreThreshold must be in (0, 1)" }
        check(detector.iouThreshold > 0f && detector.iouThreshold <= 1f) { "detector.iouThreshold must be in (0, 1]" }

        val c = genderClassifier
        validateCommon("genderClassifier", c.file, c.sha256, c.inputSize, c.layout, c.normalize)
        validateInput("genderClassifier", c.inputType, c.quantization)
        check(c.file != detector.file) { "both models use the same file" }
        check(c.logitScale == null || c.logitScale > 0f) { "genderClassifier.logitScale must be positive" }
        when (c.output.format) {
            ClassifierFormat.EMBEDDING -> {
                val dim = c.output.dim ?: fail("embedding classifier needs output.dim")
                check(dim > 0) { "genderClassifier.output.dim must be positive" }
                val prompts = c.prompts ?: fail("embedding classifier needs prompts")
                check(prompts.female.isNotEmpty() && prompts.male.isNotEmpty()) { "prompts need female and male embeddings" }
                check((prompts.female + prompts.male).all { it.size == dim }) { "every prompt embedding must have $dim values" }
            }
            ClassifierFormat.LOGITS -> {
                val labels = c.output.labels ?: fail("logits classifier needs labels")
                check(FEMALE in labels && MALE in labels) { "labels must include $FEMALE and $MALE" }
                check(labels.toSet().size == labels.size) { "labels must be unique" }
            }
        }
    }

    private fun validateCommon(
        name: String,
        file: String,
        sha256: String,
        inputSize: Int,
        layout: String,
        normalize: Normalize,
    ) {
        check(fileName.matches(file) && file != FILE_NAME) { "$name.file must be a plain file name" }
        check(hex64.matches(sha256)) { "$name.sha256 must be 64 hex digits" }
        check(inputSize in 8..2048) { "$name.inputSize out of range" }
        check(layout == "NHWC") { "$name.layout must be NHWC" }
        check(normalize.mean.size == 3 && normalize.std.size == 3) { "$name.normalize needs 3 means and 3 stds" }
        check(normalize.std.all { it > 0f }) { "$name.normalize.std must be positive" }
    }

    private fun validateInput(
        name: String,
        type: InputType,
        quantization: Quantization?,
    ) {
        check(type != InputType.INT8 || quantization != null) { "$name: int8 input needs quantization" }
        check(quantization == null || quantization.scale > 0f) { "$name.quantization.scale must be positive" }
    }

    private inline fun check(
        condition: Boolean,
        message: () -> String,
    ) {
        if (!condition) fail(message())
    }

    private fun fail(message: String): Nothing = throw ModelSpecException(message)
}

internal const val FEMALE = "female"
internal const val MALE = "male"
