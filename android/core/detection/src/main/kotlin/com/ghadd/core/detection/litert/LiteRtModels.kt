package com.ghadd.core.detection.litert

import com.ghadd.core.detection.BabyHead
import com.ghadd.core.detection.BabyScore
import com.ghadd.core.detection.BlazeFaceDecoder
import com.ghadd.core.detection.Detection
import com.ghadd.core.detection.FaceAwareGenderClassifier
import com.ghadd.core.detection.FaceDetection
import com.ghadd.core.detection.FaceDetector
import com.ghadd.core.detection.FaceGenderClassifier
import com.ghadd.core.detection.FaceRegion
import com.ghadd.core.detection.GenderClassifier
import com.ghadd.core.detection.GenderHead
import com.ghadd.core.detection.GenderResult
import com.ghadd.core.detection.Letterbox
import com.ghadd.core.detection.ModelAvailability
import com.ghadd.core.detection.ModelSpec
import com.ghadd.core.detection.PersonDetector
import com.ghadd.core.detection.PixelBounds
import com.ghadd.core.detection.PixelFrame
import com.ghadd.core.detection.Preprocessor
import com.ghadd.core.detection.TensorInput
import com.ghadd.core.detection.YoloDecoder
import com.ghadd.core.detection.padColorArray
import com.ghadd.core.model.BoundingBox
import java.io.Closeable
import java.io.File

/** YOLO person detector on LiteRT. Create, use and close it on one background thread. */
class LiteRtPersonDetector internal constructor(
    private val spec: ModelSpec.Detector,
    private val runner: TensorRunner,
) : PersonDetector {
    private val input = TensorInput(spec.inputType, spec.inputSize)
    private val output = FloatArray(runner.outputSize)
    private val letterbox = Letterbox()
    private val preprocessor = Preprocessor(spec.normalize, spec.quantization, spec.resize.padColorArray())
    private val decoder = YoloDecoder(spec)

    init {
        val expected = spec.output.shape.fold(1) { a, b -> a * b }
        require(runner.outputSize == expected) { "${spec.file}: output has ${runner.outputSize} values, models.json says $expected" }
    }

    val accelerator: String get() = runner.accelerator

    override var lastPreprocessNanos: Long = 0L
        private set

    override fun detect(frame: PixelFrame): List<Detection> {
        val start = System.nanoTime()
        letterbox.set(0f, 0f, frame.width.toFloat(), frame.height.toFloat(), spec.inputSize)
        preprocessor.fill(frame, letterbox, input)
        lastPreprocessNanos = System.nanoTime() - start
        runner.run(input, output)
        return decoder.decode(output, letterbox, frame)
    }

    override fun close() {
        runner.close()
    }
}

/** Gender classifier on LiteRT. Create, use and close it on one background thread. */
class LiteRtGenderClassifier internal constructor(
    private val spec: ModelSpec.Classifier,
    private val runner: TensorRunner,
    /** Shared with the face head when both use one encoder (decision 0043). */
    private val input: TensorInput = TensorInput(spec.inputType, spec.inputSize),
) : GenderClassifier {
    private val output = FloatArray(runner.outputSize)
    private val letterbox = Letterbox()
    private val preprocessor = Preprocessor(spec.normalize, spec.quantization, spec.resize.padColorArray())
    private val head = GenderHead(spec)

    init {
        require(runner.outputSize == spec.outputSize) {
            "${spec.file}: output has ${runner.outputSize} values, models.json says ${spec.outputSize}"
        }
    }

    val accelerator: String get() = runner.accelerator

    /** The encoder interpreter, for a face head that shares it. */
    internal val encoder: TensorRunner get() = runner

    override fun classify(
        frame: PixelFrame,
        box: BoundingBox,
    ): GenderResult {
        val left = frame.toFrameX(box.left).coerceIn(0f, frame.width.toFloat())
        val top = frame.toFrameY(box.top).coerceIn(0f, frame.height.toFloat())
        val right = frame.toFrameX(box.right).coerceIn(0f, frame.width.toFloat())
        val bottom = frame.toFrameY(box.bottom).coerceIn(0f, frame.height.toFloat())
        if (right - left < MIN_CROP || bottom - top < MIN_CROP) return GenderResult.UNKNOWN
        letterbox.set(left, top, right - left, bottom - top, spec.inputSize)
        preprocessor.fill(frame, letterbox, input)
        runner.run(input, output)
        return head.decode(output)
    }

    override fun close() {
        runner.close()
    }

    private companion object {
        /** Crops smaller than this, in frame pixels, carry no usable signal. */
        const val MIN_CROP = 4f
    }
}

/**
 * BlazeFace on LiteRT (decision 0043): looks for a face in the top square of a person box. Create, use
 * and close it on one background thread.
 */
class LiteRtFaceDetector internal constructor(
    private val spec: ModelSpec.FaceDetector,
    private val runner: TensorRunner,
) : FaceDetector {
    private val input = TensorInput(spec.inputType, spec.inputSize)
    private val boxesIndex: Int
    private val scoresIndex: Int
    private val outputs = Array(runner.outputSizes.size) { FloatArray(runner.outputSizes[it]) }
    private val letterbox = Letterbox()
    private val bounds = PixelBounds()
    private val preprocessor = Preprocessor(spec.normalize, spec.quantization, spec.resize.padColorArray())
    private val decoder = BlazeFaceDecoder(spec)

    init {
        val out = spec.output
        val sizes = runner.outputSizes.toList()
        // The output order is not part of the contract: find each output by its size.
        boxesIndex = sizes.indexOf(out.boxesShape.fold(1) { a, b -> a * b })
        scoresIndex = sizes.indexOf(out.scoresShape.fold(1) { a, b -> a * b })
        require(sizes.size == 2 && boxesIndex >= 0 && scoresIndex >= 0 && boxesIndex != scoresIndex) {
            "${spec.file}: outputs have $sizes values, models.json says ${out.boxesShape} and ${out.scoresShape}"
        }
    }

    val accelerator: String get() = runner.accelerator

    override fun detect(
        frame: PixelFrame,
        person: BoundingBox,
    ): FaceDetection? {
        val region = bounds.setFromScreen(frame, FaceRegion.search(person))
        if (!region.inside || region.width < MIN_REGION || region.height < MIN_REGION) return null
        preprocessor.fill(frame, region.into(letterbox, spec.inputSize), input)
        runner.runAll(input, outputs)
        val faces = decoder.decode(outputs[boxesIndex], outputs[scoresIndex], letterbox, frame)
        return faces.firstOrNull()?.copy(alone = faces.size == 1)
    }

    override fun close() {
        runner.close()
    }

    private companion object {
        /** Regions smaller than this, in frame pixels, cannot hold a usable face. */
        const val MIN_REGION = 8
    }
}

/**
 * Face gender classifier on LiteRT (decision 0043): grows the face box by `crop.expand`, crops,
 * letterboxes, and applies the face head. It may share its encoder interpreter with the body
 * classifier. Create, use and close it on one background thread.
 */
class LiteRtFaceGenderClassifier internal constructor(
    private val spec: ModelSpec.Classifier,
    private val runner: TensorRunner,
    private val input: TensorInput = TensorInput(spec.inputType, spec.inputSize),
    /** Decision 0062: the age head, only for the encoder files it was checked on. */
    private val babyHead: BabyHead? = BabyHead.forEncoder(spec.sha256),
) : FaceGenderClassifier {
    private val output = FloatArray(runner.outputSize)
    private val letterbox = Letterbox()
    private val bounds = PixelBounds()
    private val preprocessor = Preprocessor(spec.normalize, spec.quantization, spec.resize.padColorArray())
    private val head = GenderHead(spec)
    private val expand = spec.crop?.expand ?: 0f

    override var lastBaby: BabyScore? = null
        private set

    init {
        require(runner.outputSize == spec.outputSize) {
            "${spec.file}: output has ${runner.outputSize} values, models.json says ${spec.outputSize}"
        }
    }

    val accelerator: String get() = runner.accelerator

    override fun classify(
        frame: PixelFrame,
        face: BoundingBox,
    ): GenderResult {
        lastBaby = null
        val crop = bounds.setFromScreen(frame, face, expand)
        if (!crop.inside || crop.width < MIN_CROP || crop.height < MIN_CROP) return GenderResult.UNKNOWN
        preprocessor.fill(frame, crop.into(letterbox, spec.inputSize), input)
        runner.run(input, output)
        lastBaby = babyHead?.decode(output)
        return head.decode(output)
    }

    override fun close() {
        runner.close()
    }

    private companion object {
        const val MIN_CROP = 4
    }
}

/**
 * The models, opened together. Close it on the thread that opened it. [faceDetector] and [faceGender]
 * are null when `models.json` has no usable face path.
 */
class DetectionModels internal constructor(
    val detector: LiteRtPersonDetector,
    classifier: LiteRtGenderClassifier,
    val faceDetector: LiteRtFaceDetector? = null,
    faceGender: LiteRtFaceGenderClassifier? = null,
    private var fusion: ModelSpec.Fusion? = null,
    /** Nanoseconds of one gender-model (encoder) run on the accelerator [classifier] uses (decision 0055). */
    genderModelNanos: Long = 0L,
) : Closeable {
    var classifier: LiteRtGenderClassifier = classifier
        private set

    var faceGender: LiteRtFaceGenderClassifier? = faceGender
        private set

    /**
     * One gender-model run, in milliseconds, on the accelerator the shield uses. Light mode decides
     * from it (decision 0055). After [useGpuGender] it is the time of the model now in use.
     */
    var genderModelMillis: Long = genderModelNanos / 1_000_000L
        private set

    /** The gender model for the graphics chip, once [useGpuGender] put it in use (decision 0057). */
    private var gpu: GpuGenderModel? = null

    /** True once the gender check runs on the graphics chip. */
    val gpuGender: Boolean get() = gpu != null

    /**
     * The classifier for person crops: with the face path when it is there (decision 0043), else the
     * body [classifier]. Closing [DetectionModels] closes its parts; do not close this one.
     */
    var personGender: GenderClassifier = buildPersonGender()
        private set

    private fun buildPersonGender(): GenderClassifier {
        val faces = faceDetector ?: return classifier
        val faceHead = faceGender ?: return classifier
        val rule = fusion ?: return classifier
        return FaceAwareGenderClassifier(classifier, faces, faceHead, rule)
    }

    /**
     * Decision 0057: switches the gender check to [gpu]: its encoder, body head, face head and
     * fusion values together. Without a face path the body head runs alone, as before. [switch]
     * gets the new person classifier; after it returns, the default gender runner is closed.
     * Call it on the thread that runs the models, so no capture runs in between. This object owns
     * [gpu] from then on.
     */
    fun useGpuGender(
        gpu: GpuGenderModel,
        switch: (GenderClassifier) -> Unit,
    ) {
        val oldBody = classifier
        val oldFace = faceGender
        val faces = faceDetector != null && oldFace != null && fusion != null
        this.gpu = gpu
        classifier = gpu.body
        faceGender = if (faces) gpu.face else null
        fusion = if (faces) gpu.fusion else null
        genderModelMillis = gpu.runMillis
        personGender = buildPersonGender()
        switch(personGender)
        try {
            oldBody.close()
        } finally {
            oldFace?.close()
        }
    }

    override fun close() {
        detector.close()
        faceDetector?.close()
        val gpu = gpu
        if (gpu != null) {
            gpu.close()
        } else {
            classifier.close()
            faceGender?.close()
        }
    }

    companion object {
        /**
         * Opens the models from [ready], each on the faster of GPU and CPU. Call it on the thread
         * that will run them: GPU contexts are bound to their thread. Throws if the detector or the
         * body classifier does not match its `models.json` entry. Face models that do not open only
         * turn the face path off ([onFaceError] gets the reason).
         */
        fun open(
            ready: ModelAvailability.Ready,
            preferGpu: Boolean = true,
            cpuThreads: Int = DEFAULT_CPU_THREADS,
            onFaceError: (Exception) -> Unit = {},
        ): DetectionModels {
            val spec = ready.spec
            val detector =
                openOrClose(
                    TensorRunner.openFastest(ready.detectorFile, spec.detector.inputType, spec.detector.inputSize, preferGpu, cpuThreads),
                ) {
                    LiteRtPersonDetector(spec.detector, it)
                }
            val c = spec.genderClassifier
            // One interpreter and one input buffer for the body and face heads when they share the encoder.
            val shared = spec.hasFacePath && spec.faceSharesEncoder
            val input = TensorInput(c.inputType, c.inputSize)
            var genderNanos = 0L
            val classifier =
                try {
                    val opened = TensorRunner.openFastestTimed(ready.classifierFile, c.inputType, c.inputSize, preferGpu, cpuThreads)
                    // Decision 0055: one run decides light mode. Timed here, on the blank input, when only the CPU was tried.
                    genderNanos = opened.runNanos ?: openOrClose(opened.runner) { TensorRunner.timeOneRun(it, input) }
                    openOrClose(if (shared) SharedTensorRunner(opened.runner, users = 2) else opened.runner) {
                        LiteRtGenderClassifier(c, it, input)
                    }
                } catch (e: RuntimeException) {
                    detector.close()
                    throw e
                }
            val encoder = if (shared) classifier.encoder else null
            val faces = openFaces(ready, preferGpu, cpuThreads, onFaceError, encoder, input)
            if (shared && faces == null) encoder?.close() // the face head's share
            return DetectionModels(detector, classifier, faces?.first, faces?.second, spec.faceGender?.fusion, genderNanos)
        }

        private fun openFaces(
            ready: ModelAvailability.Ready,
            preferGpu: Boolean,
            cpuThreads: Int,
            onFaceError: (Exception) -> Unit,
            encoder: TensorRunner?,
            input: TensorInput,
        ): Pair<LiteRtFaceDetector, LiteRtFaceGenderClassifier>? {
            val d = ready.spec.faceDetector ?: return null
            val g = ready.spec.faceGender ?: return null
            val detectorFile: File = ready.faceDetectorFile ?: return null
            val genderFile: File = ready.faceGenderFile ?: return null
            var detector: LiteRtFaceDetector? = null
            return try {
                detector =
                    openOrClose(TensorRunner.openFastest(detectorFile, d.inputType, d.inputSize, preferGpu, cpuThreads)) {
                        LiteRtFaceDetector(d, it)
                    }
                val gender =
                    if (encoder != null) {
                        LiteRtFaceGenderClassifier(g, encoder, input)
                    } else {
                        openOrClose(TensorRunner.openFastest(genderFile, g.inputType, g.inputSize, preferGpu, cpuThreads)) {
                            LiteRtFaceGenderClassifier(g, it)
                        }
                    }
                detector to gender
            } catch (e: Exception) {
                detector?.close()
                onFaceError(e)
                null
            }
        }

        private inline fun <T> openOrClose(
            runner: TensorRunner,
            make: (TensorRunner) -> T,
        ): T =
            try {
                make(runner)
            } catch (e: RuntimeException) {
                runner.close()
                throw e
            }

        /** Two threads leave cores for the app in front, which matters more for smoothness. */
        const val DEFAULT_CPU_THREADS = 2
    }
}
