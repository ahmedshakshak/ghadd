package com.ghadd.core.detection

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Transient
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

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
 *
 * The face path (decision 0043) is optional: [faceDetector] and [faceGender] come together or not at
 * all. Missing or invalid face sections turn the face path off and leave the rest usable;
 * [faceProblem] then says why, for logs.
 *
 * [gpu] is optional too (decision 0057): a second encoder file for the graphics chip, with its own
 * heads. A missing or invalid `gpu` section leaves the rest usable; [gpuProblem] then says why.
 */
@Serializable
data class ModelSpec(
    val version: Int,
    val detector: Detector,
    val genderClassifier: Classifier,
    val faceDetector: FaceDetector? = null,
    val faceGender: Classifier? = null,
    val gpu: Gpu? = null,
    @Transient val faceProblem: String? = null,
    @Transient val gpuProblem: String? = null,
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

    /** Letterbox padding color, R, G, B in 0..255. Absent means gray 114. */
    @Serializable
    data class Resize(
        val mode: String = "letterbox",
        val padColor: List<Int> = DEFAULT_PAD_COLOR,
    )

    /** Grows a box by [expand] of its width and height on each side before cropping. */
    @Serializable
    data class Crop(
        val expand: Float = 0f,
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
        val resize: Resize? = null,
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

    /**
     * A linear head on an `embedding` output (decision 0043): P(female) = sigmoid(weights · e + bias),
     * with e the L2-normalized embedding. Lets one encoder file serve several heads.
     */
    @Serializable
    data class Head(
        val weights: List<Float>,
        val bias: Float,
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
        /** The file size in bytes. The app checks it before it uses a downloaded file (decision 0057). */
        val size: Long? = null,
        val license: String,
        val source: String,
        val inputSize: Int,
        val inputType: InputType,
        val layout: String = "NHWC",
        val normalize: Normalize,
        val quantization: Quantization? = null,
        val resize: Resize? = null,
        /** Read for [faceGender] only; the body classifier crops the detector box as it is. */
        val crop: Crop? = null,
        val output: ClassifierOutput,
        /** For `embedding`: used when present; else the zero-shot [prompts]. */
        val head: Head? = null,
        val prompts: Prompts? = null,
        /** Multiplies cosine similarities before the softmax. CLIP's learned value is about 100. */
        val logitScale: Float? = null,
        /** Required in [faceGender]: how face and body answers combine. */
        val fusion: Fusion? = null,
    ) {
        /** True when [other] can run on the same interpreter: same file and the same input and output. */
        fun sharesEncoderWith(other: Classifier): Boolean =
            file == other.file &&
                sha256.equals(other.sha256, ignoreCase = true) &&
                inputSize == other.inputSize &&
                inputType == other.inputType &&
                layout == other.layout &&
                normalize == other.normalize &&
                quantization == other.quantization &&
                resize.padColorList() == other.resize.padColorList() &&
                output == other.output

        val effectiveLogitScale: Float get() = logitScale ?: DEFAULT_LOGIT_SCALE

        /** Floats in one output: the embedding size or the label count. */
        val outputSize: Int
            get() =
                when (output.format) {
                    ClassifierFormat.EMBEDDING -> output.dim ?: 0
                    ClassifierFormat.LOGITS -> output.labels?.size ?: 0
                }
    }

    /** Where the face detector looks inside a person box. `topSquare`: the top of the box, as tall as the box is wide. */
    @Serializable
    data class Region(
        val mode: String,
    )

    /** One group of SSD anchors: a grid of ceil(inputSize / stride) cells per side, [perCell] anchors per cell. */
    @Serializable
    data class AnchorGroup(
        val stride: Int,
        val perCell: Int,
    )

    /**
     * BlazeFace output: `boxes` `[1, anchors, values]` (cx, cy, w, h in input pixels, cx and cy relative to
     * the anchor center, then keypoints) and `scores` `[1, anchors, 1]` (logits).
     */
    @Serializable
    data class FaceDetectorOutput(
        val format: String,
        val boxesShape: List<Int>,
        val scoresShape: List<Int>,
        val anchors: List<AnchorGroup>,
        val anchorOffset: Float = 0.5f,
    ) {
        val anchorCount: Int get() = boxesShape[1]
        val boxValues: Int get() = boxesShape[2]

        /** Anchors that [anchors] make for a square input of side [inputSize]. */
        fun anchorsFor(inputSize: Int): Int = anchors.sumOf { g -> ((inputSize + g.stride - 1) / g.stride).let { it * it } * g.perCell }
    }

    @Serializable
    data class FaceDetector(
        val file: String,
        val sha256: String,
        val license: String,
        val source: String,
        val inputSize: Int,
        val inputType: InputType,
        val layout: String = "NHWC",
        val normalize: Normalize,
        val quantization: Quantization? = null,
        val resize: Resize? = null,
        val region: Region,
        val output: FaceDetectorOutput,
        val scoreThreshold: Float,
        val iouThreshold: Float,
    )

    /**
     * How a face answer and a body answer combine (decision 0043). A face is usable when its detector
     * score is at least [minFaceScore] and its shorter side is at least [minFaceSize] frame pixels.
     * When face and body disagree, the face wins only if it is at least [faceSure] sure and the body is
     * less than [bodySure] sure; otherwise there is no answer.
     */
    @Serializable
    data class Fusion(
        val minFaceScore: Float,
        val minFaceSize: Float,
        val faceSure: Float,
        val bodySure: Float,
    )

    /**
     * The gender encoder for the graphics chip (decision 0057). [genderClassifier] and [faceGender]
     * name one file. Each has its own head, and [faceGender] its own fusion. They replace the default
     * pair together, never one alone.
     */
    @Serializable
    data class Gpu(
        val genderClassifier: Classifier,
        val faceGender: Classifier,
    ) {
        val file: String get() = genderClassifier.file
        val sha256: String get() = genderClassifier.sha256

        /** Null when `models.json` gives no size. The app then never downloads the file. */
        val size: Long? get() = genderClassifier.size
    }

    /** File names and sha256 of the detector and the body classifier. Both are required. */
    val files: List<Pair<String, String>> get() = listOf(detector.file to detector.sha256, genderClassifier.file to genderClassifier.sha256)

    /** True when [faceDetector] and [faceGender] are both set and valid. */
    val hasFacePath: Boolean get() = faceDetector != null && faceGender != null

    /** File names and sha256 of the face models; empty without a face path. */
    val faceFiles: List<Pair<String, String>>
        get() {
            val d = faceDetector ?: return emptyList()
            val g = faceGender ?: return emptyList()
            // A face head on the body classifier's encoder needs no file of its own.
            return listOf(d.file to d.sha256, g.file to g.sha256).filter { (name, _) -> files.none { it.first == name } }
        }

    /** True when the face head runs on the body classifier's encoder file (decision 0043). */
    val faceSharesEncoder: Boolean get() = faceGender?.file == genderClassifier.file

    /** This spec with the face path turned off, and the reason. */
    fun withoutFaces(problem: String): ModelSpec = copy(faceDetector = null, faceGender = null, faceProblem = problem)

    /** This spec with no model for the graphics chip, and the reason. */
    fun withoutGpu(problem: String): ModelSpec = copy(gpu = null, gpuProblem = problem)

    companion object {
        const val SUPPORTED_VERSION = 1
        const val FILE_NAME = "models.json"
        const val DEFAULT_LOGIT_SCALE = 100f
        const val FACE_DETECTOR = "faceDetector"
        const val FACE_GENDER = "faceGender"
        const val GPU = "gpu"
        val DEFAULT_PAD_COLOR = listOf(114, 114, 114)

        private val json = Json { ignoreUnknownKeys = true }
        private val fileName = Regex("[A-Za-z0-9._-]+")
        private val hex64 = Regex("[0-9a-fA-F]{64}")

        /**
         * Parses and validates [text]. Throws [ModelSpecException] when the detector or the body
         * classifier is missing or invalid. Bad face sections only turn the face path off. A bad
         * `gpu` section only drops the model for the graphics chip.
         */
        fun parse(text: String): ModelSpec {
            val root =
                decoding { json.parseToJsonElement(text) as? JsonObject }
                    ?: throw ModelSpecException("malformed models.json: not an object")
            val spec = decoding { json.decodeFromJsonElement(serializer(), JsonObject(root - FACE_DETECTOR - FACE_GENDER - GPU)) }
            spec.validate()
            return spec.withFaceSections(root).withGpuSection(root)
        }

        private fun <T> decoding(block: () -> T): T =
            try {
                block()
            } catch (e: SerializationException) {
                throw ModelSpecException("malformed models.json: ${e.message}", e)
            } catch (e: IllegalArgumentException) {
                throw ModelSpecException("malformed models.json: ${e.message}", e)
            }

        private fun ModelSpec.withFaceSections(root: JsonObject): ModelSpec {
            val detectorJson = root[FACE_DETECTOR]
            val genderJson = root[FACE_GENDER]
            if (detectorJson == null && genderJson == null) return this
            if (detectorJson == null || genderJson == null) return withoutFaces("$FACE_DETECTOR and $FACE_GENDER must come together")
            val withFaces =
                try {
                    decoding {
                        copy(
                            faceDetector = json.decodeFromJsonElement(FaceDetector.serializer(), detectorJson),
                            faceGender = json.decodeFromJsonElement(Classifier.serializer(), genderJson),
                        )
                    }
                } catch (e: ModelSpecException) {
                    return withoutFaces(e.message ?: "malformed face sections")
                }
            return try {
                withFaces.validateFaces()
                withFaces
            } catch (e: ModelSpecException) {
                withoutFaces(e.message ?: "invalid face sections")
            }
        }

        private fun ModelSpec.withGpuSection(root: JsonObject): ModelSpec {
            val gpuJson = root[GPU] ?: return this
            val withGpu =
                try {
                    decoding { copy(gpu = json.decodeFromJsonElement(Gpu.serializer(), gpuJson)) }
                } catch (e: ModelSpecException) {
                    return withoutGpu(e.message ?: "malformed $GPU section")
                }
            return try {
                withGpu.validateGpu()
                withGpu
            } catch (e: ModelSpecException) {
                withoutGpu(e.message ?: "invalid $GPU section")
            }
        }
    }

    fun validate() {
        check(version == SUPPORTED_VERSION) { "unsupported models.json version $version" }
        validateCommon("detector", detector.file, detector.sha256, detector.inputSize, detector.layout, detector.normalize)
        validateInput("detector", detector.inputType, detector.quantization)
        validateResize("detector", detector.resize)
        val out = detector.output
        check(out.format == "yolo") { "detector.output.format must be yolo" }
        check(out.boxFormat == "cxcywh") { "detector.output.boxFormat must be cxcywh" }
        check(out.shape.size == 3 && out.shape[0] == 1) { "detector.output.shape must be [1, 4 + classes, anchors]" }
        check(out.channels >= 5 && out.anchors >= 1) { "detector.output.shape is too small" }
        check(out.personClass in 0 until out.channels - 4) { "detector.output.personClass out of range" }
        check(detector.scoreThreshold > 0f && detector.scoreThreshold < 1f) { "detector.scoreThreshold must be in (0, 1)" }
        check(detector.iouThreshold > 0f && detector.iouThreshold <= 1f) { "detector.iouThreshold must be in (0, 1]" }

        validateClassifier("genderClassifier", genderClassifier)
        check(genderClassifier.file != detector.file) { "both models use the same file" }
    }

    /** Checks the face sections. Call only when both are set. */
    internal fun validateFaces() {
        val d = faceDetector ?: fail("$FACE_DETECTOR missing")
        val g = faceGender ?: fail("$FACE_GENDER missing")
        validateCommon(FACE_DETECTOR, d.file, d.sha256, d.inputSize, d.layout, d.normalize)
        validateInput(FACE_DETECTOR, d.inputType, d.quantization)
        validateResize(FACE_DETECTOR, d.resize)
        check(d.region.mode == TOP_SQUARE) { "$FACE_DETECTOR.region.mode must be $TOP_SQUARE" }
        val out = d.output
        check(out.format == "blazeface") { "$FACE_DETECTOR.output.format must be blazeface" }
        check(out.boxesShape.size == 3 && out.boxesShape[0] == 1 && out.boxesShape[2] >= 4) {
            "$FACE_DETECTOR.output.boxesShape must be [1, anchors, 4+]"
        }
        check(out.scoresShape == listOf(1, out.anchorCount, 1)) { "$FACE_DETECTOR.output.scoresShape must be [1, anchors, 1]" }
        check(
            out.anchors.isNotEmpty() && out.anchors.all { it.stride > 0 && it.perCell > 0 },
        ) { "$FACE_DETECTOR.output.anchors are invalid" }
        check(out.anchorOffset in 0f..1f) { "$FACE_DETECTOR.output.anchorOffset must be in [0, 1]" }
        check(out.anchorsFor(d.inputSize) == out.anchorCount) {
            "$FACE_DETECTOR has ${out.anchorsFor(d.inputSize)} anchors, output says ${out.anchorCount}"
        }
        check(d.scoreThreshold > 0f && d.scoreThreshold < 1f) { "$FACE_DETECTOR.scoreThreshold must be in (0, 1)" }
        check(d.iouThreshold > 0f && d.iouThreshold <= 1f) { "$FACE_DETECTOR.iouThreshold must be in (0, 1]" }
        validateClassifier(FACE_GENDER, g)
        validateFaceHead(FACE_GENDER, g)
        val names = listOf(detector.file, genderClassifier.file, d.file)
        check(names.toSet().size == names.size) { "two models use the same file" }
        // The face head may run on the body classifier's encoder, if both describe that file the same way.
        check(g.file != detector.file && g.file != d.file) { "$FACE_GENDER uses another model's file" }
        check(g.file != genderClassifier.file || g.sharesEncoderWith(genderClassifier)) {
            "$FACE_GENDER shares ${g.file} with genderClassifier but describes it differently"
        }
    }

    /** Checks the `gpu` section (decision 0057). Call only when it is set. */
    internal fun validateGpu() {
        val g = gpu ?: fail("$GPU missing")
        val body = g.genderClassifier
        val face = g.faceGender
        validateClassifier("$GPU.genderClassifier", body)
        validateClassifier("$GPU.$FACE_GENDER", face)
        // The graphics chip takes float input only.
        check(body.inputType == InputType.FLOAT32 && face.inputType == InputType.FLOAT32) { "$GPU models need float32 input" }
        validateFaceHead("$GPU.$FACE_GENDER", face)
        check(face.sharesEncoderWith(body) && face.size == body.size) {
            "$GPU.$FACE_GENDER and $GPU.genderClassifier must describe one file the same way"
        }
        check(body.size == null || body.size > 0L) { "$GPU.genderClassifier.size must be positive" }
        val others = listOfNotNull(detector.file, genderClassifier.file, faceDetector?.file, faceGender?.file)
        check(body.file !in others) { "$GPU uses another model's file" }
    }

    /** The crop and fusion values of a face head. */
    private fun validateFaceHead(
        name: String,
        g: Classifier,
    ) {
        val expand = g.crop?.expand ?: 0f
        check(expand in 0f..1f) { "$name.crop.expand must be in [0, 1]" }
        val f = g.fusion ?: fail("$name needs fusion")
        check(f.minFaceScore in 0f..1f && f.minFaceSize >= 0f) { "$name.fusion face limits are invalid" }
        check(f.faceSure in 0.5f..1f && f.bodySure in 0.5f..1f) { "$name.fusion sure values must be in [0.5, 1]" }
    }

    private fun validateClassifier(
        name: String,
        c: Classifier,
    ) {
        validateCommon(name, c.file, c.sha256, c.inputSize, c.layout, c.normalize)
        validateInput(name, c.inputType, c.quantization)
        validateResize(name, c.resize)
        check(c.logitScale == null || c.logitScale > 0f) { "$name.logitScale must be positive" }
        when (c.output.format) {
            ClassifierFormat.EMBEDDING -> {
                val dim = c.output.dim ?: fail("$name: embedding classifier needs output.dim")
                check(dim > 0) { "$name.output.dim must be positive" }
                val head = c.head
                if (head != null) {
                    check(head.weights.size == dim) { "$name.head must have $dim weights" }
                    check(head.bias.isFinite() && head.weights.all { it.isFinite() }) { "$name.head must be finite" }
                } else {
                    val prompts = c.prompts ?: fail("$name: embedding classifier needs a head or prompts")
                    check(prompts.female.isNotEmpty() && prompts.male.isNotEmpty()) { "prompts need female and male embeddings" }
                    check((prompts.female + prompts.male).all { it.size == dim }) { "every prompt embedding must have $dim values" }
                }
            }
            ClassifierFormat.LOGITS -> {
                val labels = c.output.labels ?: fail("$name: logits classifier needs labels")
                check(FEMALE in labels && MALE in labels) { "labels must include $FEMALE and $MALE" }
                check(labels.toSet().size == labels.size) { "labels must be unique" }
            }
        }
    }

    private fun validateResize(
        name: String,
        resize: Resize?,
    ) {
        if (resize == null) return
        check(resize.mode == "letterbox") { "$name.resize.mode must be letterbox" }
        check(resize.padColor.size == 3 && resize.padColor.all { it in 0..255 }) { "$name.resize.padColor needs 3 values in 0..255" }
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
internal const val TOP_SQUARE = "topSquare"

/** R, G, B padding of [ModelSpec.Resize], or gray 114. */
internal fun ModelSpec.Resize?.padColorList(): List<Int> = this?.padColor ?: ModelSpec.DEFAULT_PAD_COLOR

internal fun ModelSpec.Resize?.padColorArray(): IntArray = padColorList().toIntArray()
