package com.ghadd.core.detection.litert

import com.ghadd.core.detection.ModelSpec
import com.ghadd.core.detection.TensorInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Decision 0055: one gender-model run decides light mode. Timing a CPU-only runner stays cheap. */
class GenderModelTimingTest {
    /** Each run takes [millis]; the first run (the warm-up) takes ten times longer. */
    private class SleepingRunner(
        private val millis: Long,
    ) : TensorRunner {
        var runs = 0
        override val accelerator = "cpu"
        override val outputSizes = intArrayOf(2)

        override fun run(
            input: TensorInput,
            output: FloatArray,
        ) {
            Thread.sleep(if (runs == 0) millis * 10 else millis)
            runs++
        }

        override fun runAll(
            input: TensorInput,
            outputs: Array<FloatArray>,
        ) = run(input, outputs[0])

        override fun close() = Unit
    }

    @Test
    fun `a runner openFastest did not time costs one warm-up run and one timed run`() {
        val runner = SleepingRunner(millis = 20)
        val nanos = TensorRunner.timeOneRun(runner, TensorInput(ModelSpec.InputType.FLOAT32, 1))
        assertEquals(2, runner.runs)
        // The warm-up run is not counted.
        val millis = nanos / 1_000_000
        assertTrue("$millis ms", millis in 20L until 200L)
    }
}
