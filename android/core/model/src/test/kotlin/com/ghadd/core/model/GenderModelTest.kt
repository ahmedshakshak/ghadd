package com.ghadd.core.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** Decision 0057: when the shield tries, and keeps, the gender model for the graphics chip. */
class GenderModelTest {
    @Test
    fun `only a phone above the slow line tries the graphics chip`() {
        // A Galaxy M31: the default model takes 1.2 to 1.6 s on the processor.
        assertEquals(true, GpuGenderChoice.shouldTry(1217L))
        assertEquals(true, GpuGenderChoice.shouldTry(LightMode.SLOW_GENDER_MODEL_MILLIS + 1))
        // At the line or below, and not measured: the file is never loaded. A Galaxy S942B takes 39 ms.
        assertEquals(false, GpuGenderChoice.shouldTry(LightMode.SLOW_GENDER_MODEL_MILLIS))
        assertEquals(false, GpuGenderChoice.shouldTry(39L))
        assertEquals(false, GpuGenderChoice.shouldTry(null))
    }

    @Test
    fun `the shield switches only to a model that compiled and is faster`() {
        // Measured on a Galaxy M31: 233 ms on the graphics chip against 1217 ms.
        assertNull(GpuGenderChoice.verdict(defaultMillis = 1217L, compiled = true, gpuMillis = 233L))
        assertNull(GpuGenderChoice.verdict(defaultMillis = 200L, compiled = true, gpuMillis = 199L))
        // As fast is not faster. The float16 file took 2040 ms on the processor.
        assertEquals(GpuGenderSkip.NOT_FASTER, GpuGenderChoice.verdict(200L, compiled = true, gpuMillis = 200L))
        assertEquals(GpuGenderSkip.NOT_FASTER, GpuGenderChoice.verdict(1217L, compiled = true, gpuMillis = 2040L))
        assertEquals(GpuGenderSkip.COMPILE_FAILED, GpuGenderChoice.verdict(1217L, compiled = false, gpuMillis = null))
        assertEquals(GpuGenderSkip.COMPILE_FAILED, GpuGenderChoice.verdict(1217L, compiled = true, gpuMillis = null))
        // A fast phone stays on the default model, whatever the graphics chip could do.
        assertEquals(GpuGenderSkip.FAST_PHONE, GpuGenderChoice.verdict(150L, compiled = true, gpuMillis = 10L))
        assertEquals(GpuGenderSkip.FAST_PHONE, GpuGenderChoice.verdict(39L, compiled = true, gpuMillis = 10L))
        assertEquals(GpuGenderSkip.FAST_PHONE, GpuGenderChoice.verdict(null, compiled = true, gpuMillis = 10L))
    }

    @Test
    fun `the status names the model in use`() {
        assertEquals("default", GenderModelStatus().inUse)
        assertEquals("default", GenderModelStatus(skip = GpuGenderSkip.NOT_FASTER).inUse)
        assertEquals("gpu", GenderModelStatus(gpu = true).inUse)
        assertEquals(
            listOf("no file", "fast phone", "compile failed", "not faster", "crash guard"),
            GpuGenderSkip.entries.map { it.label },
        )
    }

    @Test
    fun `an error text is put on one line and cut to a safe length`() {
        assertEquals("Failed to compile model: bad op", GenderModelStatus.trimDetail("  Failed to compile model:\n\tbad   op "))
        assertEquals(GenderModelStatus.MAX_DETAIL, GenderModelStatus.trimDetail("x".repeat(5_000))!!.length)
        assertEquals(300, GenderModelStatus.MAX_DETAIL)
        assertNull(GenderModelStatus.trimDetail(null))
        assertNull(GenderModelStatus.trimDetail("  \n "))
    }
}
