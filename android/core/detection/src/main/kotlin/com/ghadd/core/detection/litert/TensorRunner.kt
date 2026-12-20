package com.ghadd.core.detection.litert

import android.util.Log
import com.ghadd.core.detection.ModelSpec
import com.ghadd.core.detection.TensorInput
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import com.google.ai.edge.litert.Environment
import com.google.ai.edge.litert.TensorBuffer
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter
import java.io.Closeable
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService

/** Runs one LiteRT model with one input and reads its outputs as floats. Not thread-safe. */
internal interface TensorRunner : Closeable {
    /** "gpu" or "cpu", for logs. */
    val accelerator: String

    /** Values in each output tensor, in the model's order. */
    val outputSizes: IntArray

    /** Values in the first output tensor. */
    val outputSize: Int get() = outputSizes[0]

    /** Runs the model and reads the first output into [output]. */
    fun run(
        input: TensorInput,
        output: FloatArray,
    )

    /** Runs the model and reads every output; [outputs] has one array per output, sized by [outputSizes]. */
    fun runAll(
        input: TensorInput,
        outputs: Array<FloatArray>,
    )

    companion object {
        private const val TAG = "GhaddLiteRt"

        /**
         * Opens [model] on the GPU and the CPU, times both on a blank input, and keeps the faster
         * one (decision 0039). An emulated or weak GPU can be several times slower than XNNPACK.
         */
        fun openFastest(
            model: File,
            inputType: ModelSpec.InputType,
            inputSize: Int,
            preferGpu: Boolean,
            cpuThreads: Int,
        ): TensorRunner = openFastestTimed(model, inputType, inputSize, preferGpu, cpuThreads).runner

        /**
         * As [openFastest], with the median time of one run on the runner it keeps. The time is null when
         * only the CPU was tried: no GPU, a GPU that failed, or [preferGpu] false (decision 0055).
         */
        fun openFastestTimed(
            model: File,
            inputType: ModelSpec.InputType,
            inputSize: Int,
            preferGpu: Boolean,
            cpuThreads: Int,
        ): TimedRunner {
            val cpu = CpuTensorRunner(model, inputType, inputSize, cpuThreads)
            if (!preferGpu || inputType != ModelSpec.InputType.FLOAT32) return TimedRunner(cpu, null)
            val gpu =
                try {
                    GpuTensorRunner(model)
                } catch (e: Exception) {
                    Log.i(TAG, "GPU unavailable for ${model.name}, using CPU: ${e.message}")
                    return TimedRunner(cpu, null)
                } catch (e: UnsatisfiedLinkError) {
                    Log.i(TAG, "GPU library missing for ${model.name}, using CPU: ${e.message}")
                    return TimedRunner(cpu, null)
                }
            val input = TensorInput(inputType, inputSize)
            val gpuNanos =
                try {
                    runNanos(gpu, input, AcceleratorChoice.TIMED_RUNS)
                } catch (e: RuntimeException) {
                    Log.i(TAG, "GPU run failed for ${model.name}, using CPU: ${e.message}")
                    gpu.close()
                    return TimedRunner(cpu, null)
                }
            val cpuNanos = runNanos(cpu, input, AcceleratorChoice.TIMED_RUNS)
            val useGpu = AcceleratorChoice.useGpu(gpuNanos, cpuNanos)
            Log.i(
                TAG,
                "${model.name}: gpu ${gpuNanos / 1_000_000} ms, cpu ${cpuNanos / 1_000_000} ms; using ${if (useGpu) "gpu" else "cpu"}",
            )
            return if (useGpu) {
                cpu.close()
                TimedRunner(gpu, gpuNanos)
            } else {
                gpu.close()
                TimedRunner(cpu, cpuNanos)
            }
        }

        /**
         * Decision 0055: the time of one run of [runner], for a runner [openFastestTimed] did not time.
         * One warm-up run and one timed run: on a slow phone one run takes about 1.6 s.
         */
        fun timeOneRun(
            runner: TensorRunner,
            input: TensorInput,
        ): Long = runNanos(runner, input, runs = 1)

        /**
         * Decision 0057: the time of one run of a runner on the graphics chip, as [openFastestTimed]
         * times one: a warm-up run, then the median of [AcceleratorChoice.TIMED_RUNS] runs.
         */
        fun timeGpuRun(
            runner: TensorRunner,
            input: TensorInput,
        ): Long = runNanos(runner, input, AcceleratorChoice.TIMED_RUNS)

        /** One warm-up run, then the median of [runs] timed runs, in nanoseconds. */
        private fun runNanos(
            runner: TensorRunner,
            input: TensorInput,
            runs: Int,
        ): Long {
            val output = FloatArray(runner.outputSize)
            runner.run(input, output)
            val times = LongArray(runs)
            for (i in times.indices) {
                val start = System.nanoTime()
                runner.run(input, output)
                times[i] = System.nanoTime() - start
            }
            return AcceleratorChoice.median(times)
        }
    }
}

/** A runner from [TensorRunner.openFastestTimed] and the median nanoseconds of one run on it, or null when not timed. */
internal class TimedRunner(
    val runner: TensorRunner,
    val runNanos: Long?,
)

/**
 * One interpreter used by several heads (decision 0043): the body and face gender heads share the
 * TinyCLIP encoder. Each user closes it once; the last close frees the interpreter.
 */
internal class SharedTensorRunner(
    private val inner: TensorRunner,
    users: Int,
) : TensorRunner by inner {
    private var users = users

    override fun close() {
        if (users > 0 && --users == 0) inner.close()
    }
}

/**
 * Decision 0057: a runner that lives on one thread. GPU contexts stay on the thread that made them,
 * so [run], [runAll] and [close] from another thread hop to that thread and wait. Make it on its
 * thread, the only one of [executor].
 */
internal class ThreadBoundRunner(
    private val inner: TensorRunner,
    private val executor: ExecutorService,
) : TensorRunner {
    private val thread: Thread = Thread.currentThread()

    override val accelerator: String = inner.accelerator
    override val outputSizes: IntArray = inner.outputSizes

    override fun run(
        input: TensorInput,
        output: FloatArray,
    ) = onThread { inner.run(input, output) }

    override fun runAll(
        input: TensorInput,
        outputs: Array<FloatArray>,
    ) = onThread { inner.runAll(input, outputs) }

    override fun close() = onThread { inner.close() }

    private fun onThread(block: () -> Unit) {
        if (Thread.currentThread() === thread) return block()
        try {
            executor.submit(Runnable { block() }).get()
        } catch (e: ExecutionException) {
            throw e.cause ?: e
        }
    }
}

/** Where the model runtime keeps what it compiled for the graphics chip (decision 0057). */
internal class GpuSerialization(
    val dir: File,
    /** Names the model: its file's sha256. */
    val key: String,
)

/** Picks the model accelerator from measured run times (decision 0039). Pure. */
internal object AcceleratorChoice {
    /** Timed runs per accelerator, after one warm-up run. */
    const val TIMED_RUNS = 3

    /** The GPU wins ties up to this factor: it leaves the CPU to the app in front. */
    const val GPU_ALLOWANCE = 1.2f

    fun useGpu(
        gpuNanos: Long,
        cpuNanos: Long,
    ): Boolean = gpuNanos <= cpuNanos * GPU_ALLOWANCE

    fun median(times: LongArray): Long = times.sortedArray()[times.size / 2]
}

/**
 * CPU path: the classic interpreter with XNNPACK. Input and output buffers are direct and reused,
 * so a frame allocates nothing.
 */
internal class CpuTensorRunner(
    model: File,
    inputType: ModelSpec.InputType,
    inputSize: Int,
    threads: Int,
) : TensorRunner {
    private val interpreter: Interpreter
    private val inputBuffer: ByteBuffer
    private val inputFloats: FloatBuffer
    private val inputs: Array<Any>
    private val outputBuffers: Array<ByteBuffer>
    private val outputTypes: Array<DataType>
    private val outputScales: FloatArray
    private val outputZeroPoints: IntArray
    private val firstOutput: Map<Int, Any>
    private val allOutputs: Map<Int, Any>

    override val accelerator = "cpu"
    override val outputSizes: IntArray

    init {
        val options = Interpreter.Options().setNumThreads(threads).setUseXNNPACK(true)
        interpreter = Interpreter(model, options)
        try {
            val input = interpreter.getInputTensor(0)
            val expected = intArrayOf(1, inputSize, inputSize, TensorInput.CHANNELS)
            check(input.shape().contentEquals(expected)) {
                "${model.name}: input shape ${input.shape().contentToString()}, models.json says ${expected.contentToString()}"
            }
            check(input.dataType() == dataType(inputType)) { "${model.name}: input type ${input.dataType()}, models.json says $inputType" }
            inputBuffer = ByteBuffer.allocateDirect(input.numBytes()).order(ByteOrder.nativeOrder())
            inputFloats = inputBuffer.asFloatBuffer()
            inputs = arrayOf(inputBuffer)
            val count = interpreter.outputTensorCount
            val outputs = (0 until count).map { interpreter.getOutputTensor(it) }
            outputTypes = Array(count) { outputs[it].dataType() }
            for (type in outputTypes) {
                check(type == DataType.FLOAT32 || type == DataType.INT8 || type == DataType.UINT8) {
                    "${model.name}: unsupported output type $type"
                }
            }
            outputScales = FloatArray(count) { outputs[it].quantizationParams().scale }
            outputZeroPoints = IntArray(count) { outputs[it].quantizationParams().zeroPoint }
            outputSizes = IntArray(count) { outputs[it].numElements() }
            outputBuffers = Array(count) { ByteBuffer.allocateDirect(outputs[it].numBytes()).order(ByteOrder.nativeOrder()) }
            firstOutput = mapOf(0 to outputBuffers[0])
            allOutputs = outputBuffers.indices.associateWith { outputBuffers[it] }
        } catch (e: RuntimeException) {
            interpreter.close()
            throw e
        }
    }

    override fun run(
        input: TensorInput,
        output: FloatArray,
    ) {
        invoke(input, firstOutput)
        read(0, output)
    }

    override fun runAll(
        input: TensorInput,
        outputs: Array<FloatArray>,
    ) {
        invoke(input, allOutputs)
        for (i in outputBuffers.indices) read(i, outputs[i])
    }

    private fun invoke(
        input: TensorInput,
        outputs: Map<Int, Any>,
    ) {
        inputBuffer.rewind()
        if (input.type == ModelSpec.InputType.FLOAT32) {
            inputFloats.rewind()
            inputFloats.put(input.floats)
        } else {
            inputBuffer.put(input.bytes)
        }
        inputBuffer.rewind()
        for (buffer in outputBuffers) buffer.rewind()
        interpreter.runForMultipleInputsOutputs(inputs, outputs)
    }

    private fun read(
        index: Int,
        output: FloatArray,
    ) {
        val buffer = outputBuffers[index]
        val size = outputSizes[index]
        val scale = outputScales[index]
        val zeroPoint = outputZeroPoints[index]
        buffer.rewind()
        when (outputTypes[index]) {
            DataType.FLOAT32 -> buffer.asFloatBuffer().get(output, 0, size)
            DataType.INT8 -> for (i in 0 until size) output[i] = (buffer.get(i) - zeroPoint) * scale
            else -> for (i in 0 until size) output[i] = ((buffer.get(i).toInt() and 0xFF) - zeroPoint) * scale
        }
    }

    override fun close() {
        interpreter.close()
    }

    private fun dataType(type: ModelSpec.InputType): DataType =
        when (type) {
            ModelSpec.InputType.FLOAT32 -> DataType.FLOAT32
            ModelSpec.InputType.UINT8 -> DataType.UINT8
            ModelSpec.InputType.INT8 -> DataType.INT8
        }
}

/**
 * GPU path: LiteRT's compiled model API with the GPU accelerator from `litert-gpu`.
 * Input and output tensor buffers are reused; reading the output copies it once per frame.
 *
 * The accelerator set is the GPU alone. LiteRT 2.4.2 then refuses a model the GPU cannot run
 * whole; it adds the CPU by itself only for the NPU. Check that again when LiteRT is upgraded.
 * With [serialization], LiteRT saves the compiled programs there and loads them on later starts
 * (decision 0057).
 */
internal class GpuTensorRunner(
    model: File,
    serialization: GpuSerialization? = null,
) : TensorRunner {
    private val environment: Environment = Environment.create()
    private val compiled: CompiledModel
    private val inputs: List<TensorBuffer>
    private val outputs: List<TensorBuffer>

    override val accelerator = "gpu"
    override val outputSizes: IntArray

    init {
        try {
            check(Accelerator.GPU in environment.getAvailableAccelerators()) { "no GPU accelerator" }
            val options = CompiledModel.Options(Accelerator.GPU)
            if (serialization != null) {
                options.gpuOptions =
                    CompiledModel.GpuOptions(
                        serializationDir = serialization.dir.absolutePath,
                        modelCacheKey = serialization.key,
                        serializeProgramCache = true,
                    )
            }
            compiled = CompiledModel.create(model.absolutePath, options, environment)
            inputs = compiled.createInputBuffers()
            outputs = compiled.createOutputBuffers()
            outputSizes = IntArray(outputs.size) { outputs[it].readFloat().size }
        } catch (e: Exception) {
            environment.close()
            throw e
        }
    }

    override fun run(
        input: TensorInput,
        output: FloatArray,
    ) {
        inputs[0].writeFloat(input.floats)
        compiled.run(inputs, outputs)
        outputs[0].readFloat().copyInto(output, 0, 0, outputSize)
    }

    override fun runAll(
        input: TensorInput,
        outputs: Array<FloatArray>,
    ) {
        inputs[0].writeFloat(input.floats)
        compiled.run(inputs, this.outputs)
        outputs.forEachIndexed { i, into -> this.outputs[i].readFloat().copyInto(into, 0, 0, outputSizes[i]) }
    }

    override fun close() {
        inputs.forEach { it.close() }
        outputs.forEach { it.close() }
        compiled.close()
        environment.close()
    }
}
