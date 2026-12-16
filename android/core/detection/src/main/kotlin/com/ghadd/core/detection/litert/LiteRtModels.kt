package com.ghadd.core.detection.litert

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
) : GenderClassifier {
    private val input = TensorInput(spec.inputType, spec.inputSize)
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
        return decoder.decode(outputs[boxesIndex], outputs[scoresIndex], letterbox, frame).firstOrNull()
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
 * letterboxes. Create, use and close it on one background thread.
 */
class LiteRtFaceGenderClassifier internal constructor(
    private val spec: ModelSpec.Classifier,
    private val runner: TensorRunner,
) : FaceGenderClassifier {
    private val input = TensorInput(spec.inputType, spec.inputSize)
    private val output = FloatArray(runner.outputSize)
    private val letterbox = Letterbox()
    private val bounds = PixelBounds()
    private val preprocessor = Preprocessor(spec.normalize, spec.quantization, spec.resize.padColorArray())
    private val head = GenderHead(spec)
    private val expand = spec.crop?.expand ?: 0f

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
        val crop = bounds.setFromScreen(frame, face, expand)
        if (!crop.inside || crop.width < MIN_CROP || crop.height < MIN_CROP) return GenderResult.UNKNOWN
        preprocessor.fill(frame, crop.into(letterbox, spec.inputSize), input)
        runner.run(input, output)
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
    val classifier: LiteRtGenderClassifier,
    val faceDetector: LiteRtFaceDetector? = null,
    val faceGender: LiteRtFaceGenderClassifier? = null,
    private val fusion: ModelSpec.Fusion? = null,
) : Closeable {
    /**
     * The classifier for person crops: with the face path when it is there (decision 0043), else the
     * body [classifier]. Closing [DetectionModels] closes its parts; do not close this one.
     */
    val personGender: GenderClassifier =
        if (faceDetector != null && faceGender != null && fusion != null) {
            FaceAwareGenderClassifier(classifier, faceDetector, faceGender, fusion)
        } else {
            classifier
        }

    override fun close() {
        detector.close()
        classifier.close()
        faceDetector?.close()
        faceGender?.close()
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
            val classifier =
                try {
                    val c = spec.genderClassifier
                    openOrClose(TensorRunner.openFastest(ready.classifierFile, c.inputType, c.inputSize, preferGpu, cpuThreads)) {
                        LiteRtGenderClassifier(c, it)
                    }
                } catch (e: RuntimeException) {
                    detector.close()
                    throw e
                }
            val faces = openFaces(ready, preferGpu, cpuThreads, onFaceError)
            return DetectionModels(detector, classifier, faces?.first, faces?.second, spec.faceGender?.fusion)
        }

        private fun openFaces(
            ready: ModelAvailability.Ready,
            preferGpu: Boolean,
            cpuThreads: Int,
            onFaceError: (Exception) -> Unit,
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
                    openOrClose(TensorRunner.openFastest(genderFile, g.inputType, g.inputSize, preferGpu, cpuThreads)) {
                        LiteRtFaceGenderClassifier(g, it)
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
