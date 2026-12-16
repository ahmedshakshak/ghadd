package com.ghadd.core.detection.litert

import com.ghadd.core.detection.Detection
import com.ghadd.core.detection.GenderClassifier
import com.ghadd.core.detection.GenderHead
import com.ghadd.core.detection.GenderResult
import com.ghadd.core.detection.Letterbox
import com.ghadd.core.detection.ModelAvailability
import com.ghadd.core.detection.ModelSpec
import com.ghadd.core.detection.PersonDetector
import com.ghadd.core.detection.PixelFrame
import com.ghadd.core.detection.Preprocessor
import com.ghadd.core.detection.TensorInput
import com.ghadd.core.detection.YoloDecoder
import com.ghadd.core.model.BoundingBox
import java.io.Closeable

/** YOLO person detector on LiteRT. Create, use and close it on one background thread. */
class LiteRtPersonDetector internal constructor(
    private val spec: ModelSpec.Detector,
    private val runner: TensorRunner,
) : PersonDetector {
    private val input = TensorInput(spec.inputType, spec.inputSize)
    private val output = FloatArray(runner.outputSize)
    private val letterbox = Letterbox()
    private val preprocessor = Preprocessor(spec.normalize, spec.quantization)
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
    private val preprocessor = Preprocessor(spec.normalize, spec.quantization)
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

/** Both models, opened together. Close it on the thread that opened it. */
class DetectionModels internal constructor(
    val detector: LiteRtPersonDetector,
    val classifier: LiteRtGenderClassifier,
) : Closeable {
    override fun close() {
        detector.close()
        classifier.close()
    }

    companion object {
        /**
         * Opens both models from [ready], each on the faster of GPU and CPU. Call it on the thread
         * that will run them: GPU contexts are bound to their thread. Throws if a model does not
         * match its `models.json` entry.
         */
        fun open(
            ready: ModelAvailability.Ready,
            preferGpu: Boolean = true,
            cpuThreads: Int = DEFAULT_CPU_THREADS,
        ): DetectionModels {
            val spec = ready.spec
            val detectorRunner =
                TensorRunner.openFastest(ready.detectorFile, spec.detector.inputType, spec.detector.inputSize, preferGpu, cpuThreads)
            val detector =
                try {
                    LiteRtPersonDetector(spec.detector, detectorRunner)
                } catch (e: RuntimeException) {
                    detectorRunner.close()
                    throw e
                }
            val classifier =
                try {
                    val c = spec.genderClassifier
                    val runner = TensorRunner.openFastest(ready.classifierFile, c.inputType, c.inputSize, preferGpu, cpuThreads)
                    try {
                        LiteRtGenderClassifier(c, runner)
                    } catch (e: RuntimeException) {
                        runner.close()
                        throw e
                    }
                } catch (e: RuntimeException) {
                    detector.close()
                    throw e
                }
            return DetectionModels(detector, classifier)
        }

        /** Two threads leave cores for the app in front, which matters more for smoothness. */
        const val DEFAULT_CPU_THREADS = 2
    }
}
