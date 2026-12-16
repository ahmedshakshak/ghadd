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

/** Runs one LiteRT model with one input and reads its first output as floats. Not thread-safe. */
internal interface TensorRunner : Closeable {
    /** "gpu" or "cpu", for logs. */
    val accelerator: String

    /** Values in the first output tensor. */
    val outputSize: Int

    fun run(
        input: TensorInput,
        output: FloatArray,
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
        ): TensorRunner {
            val cpu = CpuTensorRunner(model, inputType, inputSize, cpuThreads)
            if (!preferGpu || inputType != ModelSpec.InputType.FLOAT32) return cpu
            val gpu =
                try {
                    GpuTensorRunner(model)
                } catch (e: Exception) {
                    Log.i(TAG, "GPU unavailable for ${model.name}, using CPU: ${e.message}")
                    return cpu
                } catch (e: UnsatisfiedLinkError) {
                    Log.i(TAG, "GPU library missing for ${model.name}, using CPU: ${e.message}")
                    return cpu
                }
            val input = TensorInput(inputType, inputSize)
            val gpuNanos =
                try {
                    medianRunNanos(gpu, input)
                } catch (e: RuntimeException) {
                    Log.i(TAG, "GPU run failed for ${model.name}, using CPU: ${e.message}")
                    gpu.close()
                    return cpu
                }
            val cpuNanos = medianRunNanos(cpu, input)
            val useGpu = AcceleratorChoice.useGpu(gpuNanos, cpuNanos)
            Log.i(
                TAG,
                "${model.name}: gpu ${gpuNanos / 1_000_000} ms, cpu ${cpuNanos / 1_000_000} ms; using ${if (useGpu) "gpu" else "cpu"}",
            )
            return if (useGpu) {
                cpu.close()
                gpu
            } else {
                gpu.close()
                cpu
            }
        }

        private fun medianRunNanos(
            runner: TensorRunner,
            input: TensorInput,
        ): Long {
            val output = FloatArray(runner.outputSize)
            runner.run(input, output)
            val times = LongArray(AcceleratorChoice.TIMED_RUNS)
            for (i in times.indices) {
                val start = System.nanoTime()
                runner.run(input, output)
                times[i] = System.nanoTime() - start
            }
            return AcceleratorChoice.median(times)
        }
    }
}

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
    private val outputBuffer: ByteBuffer
    private val outputType: DataType
    private val outputScale: Float
    private val outputZeroPoint: Int

    override val accelerator = "cpu"
    override val outputSize: Int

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
            val output = interpreter.getOutputTensor(0)
            outputType = output.dataType()
            check(outputType == DataType.FLOAT32 || outputType == DataType.INT8 || outputType == DataType.UINT8) {
                "${model.name}: unsupported output type $outputType"
            }
            outputScale = output.quantizationParams().scale
            outputZeroPoint = output.quantizationParams().zeroPoint
            outputSize = output.numElements()
            outputBuffer = ByteBuffer.allocateDirect(output.numBytes()).order(ByteOrder.nativeOrder())
        } catch (e: RuntimeException) {
            interpreter.close()
            throw e
        }
    }

    override fun run(
        input: TensorInput,
        output: FloatArray,
    ) {
        inputBuffer.rewind()
        if (input.type == ModelSpec.InputType.FLOAT32) {
            inputFloats.rewind()
            inputFloats.put(input.floats)
        } else {
            inputBuffer.put(input.bytes)
        }
        inputBuffer.rewind()
        outputBuffer.rewind()
        interpreter.run(inputBuffer, outputBuffer)
        outputBuffer.rewind()
        when (outputType) {
            DataType.FLOAT32 -> outputBuffer.asFloatBuffer().get(output, 0, outputSize)
            DataType.INT8 -> for (i in 0 until outputSize) output[i] = (outputBuffer.get(i) - outputZeroPoint) * outputScale
            else -> for (i in 0 until outputSize) output[i] = ((outputBuffer.get(i).toInt() and 0xFF) - outputZeroPoint) * outputScale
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
 */
internal class GpuTensorRunner(
    model: File,
) : TensorRunner {
    private val environment: Environment = Environment.create()
    private val compiled: CompiledModel
    private val inputs: List<TensorBuffer>
    private val outputs: List<TensorBuffer>

    override val accelerator = "gpu"
    override val outputSize: Int

    init {
        try {
            check(Accelerator.GPU in environment.getAvailableAccelerators()) { "no GPU accelerator" }
            compiled = CompiledModel.create(model.absolutePath, CompiledModel.Options(Accelerator.GPU), environment)
            inputs = compiled.createInputBuffers()
            outputs = compiled.createOutputBuffers()
            outputSize = outputs.first().readFloat().size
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

    override fun close() {
        inputs.forEach { it.close() }
        outputs.forEach { it.close() }
        compiled.close()
        environment.close()
    }
}
