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
            listOf("no file", "fast phone", "compile failed", "not faster", "crash guard", "waiting for download"),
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

    @Test
    fun `only a slow phone with a missing file downloads, and only on an unmetered network`() {
        fun decide(
            millis: Long? = 1217L,
            section: Boolean = true,
            ready: Boolean = false,
            tripped: Boolean = false,
            unmetered: Boolean = true,
        ) = GpuDownloadChoice.decide(millis, section, ready, tripped, unmetered)

        assertEquals(GpuDownloadChoice.Decision.DOWNLOAD, decide())
        // Mobile data never downloads.
        assertEquals(GpuDownloadChoice.Decision.WAIT_FOR_WIFI, decide(unmetered = false))
        // A fast phone never downloads, on any network, with or without the file.
        assertEquals(GpuDownloadChoice.Decision.FAST_PHONE, decide(millis = 39L))
        assertEquals(GpuDownloadChoice.Decision.FAST_PHONE, decide(millis = LightMode.SLOW_GENDER_MODEL_MILLIS))
        assertEquals(GpuDownloadChoice.Decision.NOT_MEASURED, decide(millis = null))
        assertEquals(GpuDownloadChoice.Decision.NO_GPU_SECTION, decide(section = false))
        assertEquals(GpuDownloadChoice.Decision.ALREADY_THERE, decide(ready = true))
        assertEquals(GpuDownloadChoice.Decision.ALREADY_THERE, decide(ready = true, unmetered = false))
        assertEquals(GpuDownloadChoice.Decision.CRASH_GUARD, decide(tripped = true))
        assertEquals(GpuDownloadChoice.Decision.CRASH_GUARD, decide(tripped = true, unmetered = false))
    }

    @Test
    fun `each decision shows a download state`() {
        val size = 77_837_520L

        fun status(decision: GpuDownloadChoice.Decision) = GpuDownloadChoice.status(decision, size)
        assertEquals(GpuDownloadStatus(GpuDownloadPhase.DOWNLOADING, bytes = 0L, size = size), status(GpuDownloadChoice.Decision.DOWNLOAD))
        assertEquals(GpuDownloadStatus(GpuDownloadPhase.WAITING_FOR_WIFI, size = size), status(GpuDownloadChoice.Decision.WAIT_FOR_WIFI))
        assertEquals(GpuDownloadStatus(GpuDownloadPhase.DOWNLOADED, size = size), status(GpuDownloadChoice.Decision.ALREADY_THERE))
        assertEquals(
            GpuDownloadStatus(GpuDownloadPhase.NOT_NEEDED, size = size, reason = "fast phone"),
            status(GpuDownloadChoice.Decision.FAST_PHONE),
        )
        assertEquals("crash guard", status(GpuDownloadChoice.Decision.CRASH_GUARD).reason)
        assertEquals("no gpu section", status(GpuDownloadChoice.Decision.NO_GPU_SECTION).reason)
        assertEquals(
            listOf("not needed", "waiting for wifi", "downloading", "downloaded", "failed"),
            GpuDownloadPhase.entries.map { it.label },
        )
    }
}
