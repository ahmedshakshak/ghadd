package com.ghadd.core.detection.litert

import com.ghadd.core.detection.ModelSpec
import com.ghadd.core.detection.TensorInput
import org.junit.Assert.assertEquals
import org.junit.Test

class SharedTensorRunnerTest {
    private class CountingRunner : TensorRunner {
        var closes = 0
        var runs = 0
        override val accelerator = "cpu"
        override val outputSizes = intArrayOf(3)

        override fun run(
            input: TensorInput,
            output: FloatArray,
        ) {
            runs++
        }

        override fun runAll(
            input: TensorInput,
            outputs: Array<FloatArray>,
        ) {
            runs++
        }

        override fun close() {
            closes++
        }
    }

    @Test
    fun `the last of its users closes the interpreter, once`() {
        val inner = CountingRunner()
        val shared = SharedTensorRunner(inner, users = 2)
        shared.run(TensorInput(ModelSpec.InputType.FLOAT32, 1), FloatArray(3))
        assertEquals(1, inner.runs)
        assertEquals(3, shared.outputSize)
        shared.close()
        assertEquals(0, inner.closes)
        shared.close()
        shared.close()
        assertEquals(1, inner.closes)
    }
}
