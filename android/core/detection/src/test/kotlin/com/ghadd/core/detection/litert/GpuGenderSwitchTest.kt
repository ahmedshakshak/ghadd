package com.ghadd.core.detection.litert

import com.ghadd.core.detection.FaceAwareGenderClassifier
import com.ghadd.core.detection.GPU_FILE
import com.ghadd.core.detection.GPU_SHA
import com.ghadd.core.detection.ModelSpec
import com.ghadd.core.detection.PixelFrame
import com.ghadd.core.detection.TensorInput
import com.ghadd.core.detection.gpuJson
import com.ghadd.core.detection.gpuModelsJson
import com.ghadd.core.detection.headClassifierJson
import com.ghadd.core.model.BoundingBox
import com.ghadd.core.model.Gender
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.exp

/**
 * Decision 0057: the switch from the default gender model to the one for the graphics chip. The
 * GPU encoder, its body head, its face head and its fusion values come together; the default
 * gender runner is closed after.
 */
class GpuGenderSwitchTest {
    /** A model runtime stand-in: fills its outputs with [values], counts runs, refuses to run once closed. */
    private class FakeRunner(
        override val accelerator: String,
        private vararg val values: FloatArray,
    ) : TensorRunner {
        var runs = 0
        var closes = 0
        override val outputSizes = IntArray(values.size) { values[it].size }

        override fun run(
            input: TensorInput,
            output: FloatArray,
        ) {
            check(closes == 0) { "$accelerator runner is closed" }
            runs++
            values[0].copyInto(output)
        }

        override fun runAll(
            input: TensorInput,
            outputs: Array<FloatArray>,
        ) {
            check(closes == 0) { "$accelerator runner is closed" }
            runs++
            values.forEachIndexed { i, v -> v.copyInto(outputs[i]) }
        }

        override fun close() {
            closes++
        }
    }

    /** The graphics chip trusts a face from 0.9 while the body is under 0.99. The default pair: 0.9 and 0.8. */
    private val gpuFusion = """{"minFaceScore": 0.5, "minFaceSize": 24, "faceSure": 0.9, "bodySure": 0.99}"""
    private val spec =
        ModelSpec.parse(
            gpuModelsJson(
                gpu =
                    gpuJson(
                        faceGender =
                            headClassifierJson(
                                weights = "[-4, 4, 0]",
                                bias = "0.2",
                                file = GPU_FILE,
                                sha = GPU_SHA,
                                face = true,
                                fusion = gpuFusion,
                            ),
                    ),
            ),
        )

    private val frame = PixelFrame().apply { reset(400, 400) }
    private val person = BoundingBox(100f, 0f, 300f, 400f)

    private val detectorRunner = FakeRunner("cpu", FloatArray(84 * 8400))

    /** One face, 100 frame pixels wide, at the top of the person: anchor 5 of the 16 px face detector. */
    private val faceRunner =
        FakeRunner(
            "cpu",
            FloatArray(16 * 16).also { floatArrayOf(0f, 0f, 8f, 8f).copyInto(it, 5 * 16) },
            FloatArray(16) { if (it == 5) 3f else -10f },
        )
    private val defaultRunner = FakeRunner("cpu", floatArrayOf(1f, 0f, 0f))
    private val gpuRunner = FakeRunner("gpu", floatArrayOf(0f, 1f, 0f))

    private fun sigmoid(x: Float) = 1f / (1f + exp(-x))

    private fun defaultModels(faces: Boolean = true): DetectionModels {
        val body = spec.genderClassifier
        val detector = LiteRtPersonDetector(spec.detector, detectorRunner)
        if (!faces) return DetectionModels(detector, LiteRtGenderClassifier(body, defaultRunner), genderModelNanos = 1_217_000_000L)
        val shared = SharedTensorRunner(defaultRunner, users = 2)
        val input = TensorInput(body.inputType, body.inputSize)
        return DetectionModels(
            detector,
            LiteRtGenderClassifier(body, shared, input),
            LiteRtFaceDetector(spec.faceDetector!!, faceRunner),
            LiteRtFaceGenderClassifier(spec.faceGender!!, shared, input),
            spec.faceGender!!.fusion,
            genderModelNanos = 1_217_000_000L,
        )
    }

    private fun gpuModel(): GpuGenderModel {
        val gpu = spec.gpu!!
        val shared = SharedTensorRunner(gpuRunner, users = 2)
        val input = TensorInput(gpu.genderClassifier.inputType, gpu.genderClassifier.inputSize)
        return GpuGenderModel(
            LiteRtGenderClassifier(gpu.genderClassifier, shared, input),
            LiteRtFaceGenderClassifier(gpu.faceGender, shared, input),
            gpu.faceGender.fusion!!,
            input,
        ).apply { runMillis = 233L }
    }

    @Test
    fun `the switch brings the gpu encoder, both heads and the gpu fusion values together`() {
        val models = defaultModels()
        assertEquals(1217L, models.genderModelMillis)
        assertFalse(models.gpuGender)

        // The default pair: body head female 0.82, face head male 0.88. Its fusion calls that a conflict.
        val before = models.personGender.classify(frame, person)
        val default = (models.personGender as FaceAwareGenderClassifier).last!!
        assertEquals(Gender.FEMALE, default.body!!.gender)
        assertEquals(sigmoid(1.5f), default.body!!.confidence, 1e-5f)
        assertEquals(Gender.MALE, default.faceGender!!.gender)
        assertEquals(Gender.UNKNOWN, before.gender)
        assertEquals(2, defaultRunner.runs)

        var switched: Any? = null
        var defaultClosedAtSwitch = -1
        models.useGpuGender(gpuModel()) {
            switched = it
            defaultClosedAtSwitch = defaultRunner.closes
        }
        assertSame(models.personGender, switched)
        assertEquals("the analyzer switches before the default runner closes", 0, defaultClosedAtSwitch)
        assertEquals("both default heads let go of the encoder", 1, defaultRunner.closes)
        assertTrue(models.gpuGender)
        assertEquals("gpu", models.classifier.accelerator)
        assertEquals("gpu", models.faceGender!!.accelerator)
        assertEquals("light mode now reads the time of the model in use", 233L, models.genderModelMillis)

        // The gpu pair on the gpu embedding: body head male 0.95, face head female 0.99.
        // The gpu fusion (bodySure 0.99) lets that face win. The default fusion (0.8) would give no answer.
        val after = models.personGender.classify(frame, person)
        val gpu = (models.personGender as FaceAwareGenderClassifier).last!!
        assertEquals(Gender.MALE, gpu.body!!.gender)
        assertEquals(sigmoid(2.9f), gpu.body!!.confidence, 1e-5f)
        assertEquals(Gender.FEMALE, gpu.faceGender!!.gender)
        assertEquals(sigmoid(4.2f), gpu.faceGender!!.confidence, 1e-5f)
        assertEquals(Gender.FEMALE, after.gender)
        assertEquals(sigmoid(4.2f), after.confidence, 1e-5f)
        assertEquals("the closed default encoder never runs again", 2, defaultRunner.runs)
        assertEquals(2, gpuRunner.runs)

        models.close()
        assertEquals(1, gpuRunner.closes)
        assertEquals(1, defaultRunner.closes)
        assertEquals(1, faceRunner.closes)
        assertEquals(1, detectorRunner.closes)
    }

    @Test
    fun `without a face path the gpu body head runs alone`() {
        val models = defaultModels(faces = false)
        assertEquals(Gender.FEMALE, models.personGender.classify(frame, person).gender)

        models.useGpuGender(gpuModel()) {}
        assertEquals(1, defaultRunner.closes)
        assertNull(models.faceGender)
        assertSame(models.classifier, models.personGender)
        val answer = models.personGender.classify(frame, person)
        assertEquals(Gender.MALE, answer.gender)
        assertEquals(sigmoid(2.9f), answer.confidence, 1e-5f)
        assertEquals(1, gpuRunner.runs)

        models.close()
        assertEquals("the unused face head lets go too", 1, gpuRunner.closes)
    }

    @Test
    fun `models that never switch close as before`() {
        val models = defaultModels()
        models.close()
        assertEquals(1, defaultRunner.closes)
        assertEquals(0, gpuRunner.closes)
    }

    @Test
    fun `a thread-bound runner runs and closes on the thread that made it`() {
        val executor = Executors.newSingleThreadExecutor { Thread(it, "test-gpu-model") }
        val threads = ArrayList<String>()
        val inner =
            object : TensorRunner {
                override val accelerator = "gpu"
                override val outputSizes = intArrayOf(3)

                override fun run(
                    input: TensorInput,
                    output: FloatArray,
                ) {
                    threads.add(Thread.currentThread().name)
                    check(output.size == 3) { "wrong output" }
                    output[0] = 7f
                }

                override fun runAll(
                    input: TensorInput,
                    outputs: Array<FloatArray>,
                ) = run(input, outputs[0])

                override fun close() {
                    threads.add("close on ${Thread.currentThread().name}")
                }
            }
        try {
            val bound = executor.submit(Callable { ThreadBoundRunner(inner, executor) }).get()
            val input = TensorInput(ModelSpec.InputType.FLOAT32, 1)
            val output = FloatArray(3)
            // From another thread, such as the shield's inference thread: a hop.
            bound.run(input, output)
            assertEquals(7f, output[0])
            // From its own thread, as during the timing: no hop, so no deadlock.
            executor.submit { bound.runAll(input, arrayOf(output)) }.get(5, TimeUnit.SECONDS)
            // The model's own error reaches the caller.
            val error = runCatching { bound.run(input, FloatArray(1)) }.exceptionOrNull()
            assertTrue(error.toString(), error is IllegalStateException && error.message == "wrong output")
            bound.close()
            assertEquals(listOf("test-gpu-model", "test-gpu-model", "test-gpu-model", "close on test-gpu-model"), threads)
            assertEquals("gpu", bound.accelerator)
            assertEquals(3, bound.outputSize)
        } finally {
            executor.shutdownNow()
        }
    }
}
