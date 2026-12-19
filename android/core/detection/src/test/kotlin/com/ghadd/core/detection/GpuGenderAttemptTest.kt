package com.ghadd.core.detection

import com.ghadd.core.model.GpuGenderSkip
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Decision 0057: the crash guard, the compile cache and one attempt on the graphics chip. */
class GpuGenderAttemptTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val sha = GPU_SHA
    private val version = 7L

    private fun marker() = File(tmp.root, "no-backup/gpu-gender-attempt")

    private fun cacheDir() = File(tmp.root, "code-cache/gpu-gender")

    @Test
    fun `the guard trips when an attempt for the same file and version never ended`() {
        val guard = GpuCrashGuard(marker())
        assertFalse(guard.tripped(sha, version))
        assertTrue(guard.arm(sha, version))
        assertEquals("$sha $version", marker().readText())
        // The process died here. Android restarts the service.
        val next = GpuCrashGuard(marker())
        assertTrue(next.tripped(sha, version))
        assertTrue("hex case does not matter", next.tripped(sha.uppercase(), version))
        // A new app version or a new file allows one new attempt.
        assertFalse(next.tripped(sha, version + 1))
        assertFalse(next.tripped(CLASSIFIER_SHA, version))
    }

    @Test
    fun `an attempt that ends, good or bad, clears the guard`() {
        val guard = GpuCrashGuard(marker())
        guard.arm(sha, version)
        guard.disarm()
        assertFalse(marker().exists())
        assertFalse(guard.tripped(sha, version))
        // Clearing twice is fine.
        guard.disarm()
    }

    @Test
    fun `a marker that cannot be written forbids the attempt`() {
        val blocked = File(tmp.newFile("a-file"), "marker")
        assertFalse(GpuCrashGuard(blocked).arm(sha, version))
        assertFalse(GpuCrashGuard(blocked).tripped(sha, version))
    }

    /** The file the fake runtime saves. The real names are the runtime's own business. */
    private fun saved(key: String = sha) = File(cacheDir(), "$key/programs.bin")

    @Test
    fun `the compile cache keeps one folder per model and drops the others`() {
        val cache = GpuCompileCache(cacheDir())
        assertEquals(File(cacheDir(), sha), cache.dir(sha))
        assertFalse("nothing saved yet", cache.prepare(sha))
        assertTrue(cache.dir(sha).isDirectory)
        saved().writeText("programs")
        saved(CLASSIFIER_SHA).apply { parentFile!!.mkdirs() }.writeText("another model")
        assertTrue(cache.prepare(sha))
        assertEquals(listOf(sha), cacheDir().list()!!.toList())
        // An empty file is no cache.
        saved().writeText("")
        assertFalse(cache.has(sha))
        saved().writeText("programs")
        cache.clear()
        assertTrue(cacheDir().list()!!.isEmpty())
        assertFalse(cache.has(sha))
    }

    /** A fake model runtime: counts compiles, saves a cache file on each, and takes the times a test sets. */
    private inner class Runtime(
        var runNanos: Long = 233_000_000L,
        var compileNanos: Long = 13_900_000_000L,
        val saves: Boolean = true,
    ) {
        val log = ArrayList<String>()
        val released = ArrayList<String>()
        var compiles = 0
        var compileError: (Int) -> Throwable? = { null }
        var runError: (Int) -> Throwable? = { null }
        var located = 0
        var fileProblem: String? = null

        /** What the marker held while the compile ran. */
        var markerDuringCompile: String? = null
        private var clock = 0L
        val guard = GpuCrashGuard(marker())

        private val attempt =
            GpuGenderAttempt(
                guard = guard,
                cache = GpuCompileCache(cacheDir()),
                compile = {
                    compiles++
                    markerDuringCompile = marker().takeIf { it.isFile }?.readText()
                    compileError(compiles)?.let { throw it }
                    clock += compileNanos
                    if (saves) saved().writeText("programs $compiles")
                    "model $compiles"
                },
                time = { model ->
                    runError(compiles)?.let { throw it }
                    log.add("timed $model")
                    runNanos
                },
                release = { released.add(it) },
                log = { log.add(it) },
                nanoTime = { clock },
            )

        fun run(defaultMillis: Long? = 1217L) =
            attempt.run(sha, version, defaultMillis, backend = "automatic") {
                located++
                fileProblem
            }
    }

    @Test
    fun `a slow phone with a faster graphics chip gets the model, with its times`() {
        val runtime = Runtime()
        val result = runtime.run()
        assertEquals("model 1", result.model)
        val status = result.status
        assertTrue(status.gpu)
        assertNull(status.skip)
        assertEquals(13_900L, status.compileMillis)
        assertEquals(false, status.cacheHit)
        assertEquals(true, status.cacheSaved)
        assertEquals(233L, status.runMillis)
        assertEquals(1217L, status.defaultMillis)
        assertEquals("automatic", status.backend)
        assertTrue("the model is the caller's now", runtime.released.isEmpty())
        // The marker was there during the compile, and is gone after.
        assertEquals("$sha $version", runtime.markerDuringCompile)
        assertFalse(marker().exists())
    }

    @Test
    fun `a later start loads the saved compile files`() {
        Runtime().run()
        val second = Runtime(compileNanos = 900_000_000L)
        val status = second.run().status
        assertTrue(status.gpu)
        assertEquals(true, status.cacheHit)
        assertEquals(900L, status.compileMillis)
    }

    @Test
    fun `a fast phone never looks for the file`() {
        for (millis in listOf(39L, 150L, null)) {
            val runtime = Runtime()
            val result = runtime.run(defaultMillis = millis)
            assertNull(result.model)
            assertEquals(GpuGenderSkip.FAST_PHONE, result.status.skip)
            assertEquals(0, runtime.located)
            assertEquals(0, runtime.compiles)
            assertFalse(marker().exists())
        }
    }

    @Test
    fun `a missing or bad file is no file, and nothing is compiled`() {
        val runtime = Runtime().apply { fileProblem = "downloaded: gender-gpu.tflite is absent; bundled: gender-gpu.tflite is absent" }
        val result = runtime.run()
        assertNull(result.model)
        assertEquals(GpuGenderSkip.NO_FILE, result.status.skip)
        assertEquals(runtime.fileProblem, result.status.detail)
        assertEquals(0, runtime.compiles)
        assertFalse(marker().exists())
    }

    @Test
    fun `a graphics chip that is not faster gives the model back`() {
        // The float16 file on a chip no faster than the processor.
        val runtime = Runtime(runNanos = 2_040_000_000L)
        val result = runtime.run()
        assertNull(result.model)
        assertFalse(result.status.gpu)
        assertEquals(GpuGenderSkip.NOT_FASTER, result.status.skip)
        assertEquals(2040L, result.status.runMillis)
        assertEquals(listOf("model 1"), runtime.released)
        assertFalse(marker().exists())
    }

    @Test
    fun `a failed compile keeps the default model and the error text`() {
        val runtime = Runtime().apply { compileError = { IllegalStateException("Failed to compile model:\n" + "x".repeat(900)) } }
        val result = runtime.run()
        assertNull(result.model)
        val status = result.status
        assertEquals(GpuGenderSkip.COMPILE_FAILED, status.skip)
        assertTrue(status.detail, status.detail!!.startsWith("IllegalStateException: Failed to compile model: xxx"))
        assertEquals(300, status.detail!!.length)
        assertEquals("automatic", status.backend)
        assertNull(status.runMillis)
        assertEquals("no retry without saved compile files", 1, runtime.compiles)
        assertFalse("a failed attempt clears the guard too", marker().exists())
    }

    @Test
    fun `a missing graphics library is a failed compile, not a crash`() {
        val runtime = Runtime().apply { compileError = { UnsatisfiedLinkError("libLiteRtClGlAccelerator.so not found") } }
        val status = runtime.run().status
        assertEquals(GpuGenderSkip.COMPILE_FAILED, status.skip)
        assertTrue(status.detail!!.contains("UnsatisfiedLinkError"))
    }

    @Test
    fun `a run that fails releases the model`() {
        val runtime = Runtime().apply { runError = { IllegalStateException("run failed") } }
        val result = runtime.run()
        assertEquals(GpuGenderSkip.COMPILE_FAILED, result.status.skip)
        assertEquals(listOf("model 1"), runtime.released)
    }

    @Test
    fun `stale compile files are deleted and the model compiles again, once`() {
        Runtime().run()
        // The saved files no longer load, for example after a driver update.
        val stale = Runtime().apply { compileError = { n -> if (n == 1) IllegalStateException("Deserialization failed.") else null } }
        val result = stale.run()
        assertEquals("model 2", result.model)
        assertEquals(2, stale.compiles)
        assertEquals("the second compile had no saved files", false, result.status.cacheHit)
        assertEquals(true, result.status.cacheSaved)
        assertEquals("programs 2", saved().readText())
        assertTrue(stale.log.first(), stale.log.first().contains("saved compile files do not load"))

        // Saved files that make a run fail count the same.
        val badRun = Runtime().apply { runError = { n -> if (n == 1) IllegalStateException("bad program") else null } }
        val rerun = badRun.run()
        assertEquals("model 2", rerun.model)
        assertEquals(listOf("model 1"), badRun.released)

        // Still failing after the retry: the default model stays.
        val broken = Runtime().apply { compileError = { IllegalStateException("no OpenCL") } }
        val failed = broken.run()
        assertEquals(GpuGenderSkip.COMPILE_FAILED, failed.status.skip)
        assertEquals(2, broken.compiles)
        assertFalse(marker().exists())
    }

    @Test
    fun `an attempt that killed the process is not tried again for this file and version`() {
        val crashed = Runtime()
        crashed.compileError = { throw ProcessDied() }
        try {
            crashed.run()
        } catch (e: ProcessDied) {
            // The real process would be gone. Its `finally` never ran: put the marker back.
            crashed.guard.arm(sha, version)
        }
        saved().apply { parentFile!!.mkdirs() }.writeText("half written")

        val next = Runtime()
        val result = next.run()
        assertNull(result.model)
        assertEquals(GpuGenderSkip.CRASH_GUARD, result.status.skip)
        assertEquals(0, next.compiles)
        assertEquals("the file is not even hashed", 0, next.located)
        assertTrue("the marker stays, so every later start skips too", marker().exists())
        assertTrue("saved compile files may be what crashed", cacheDir().list()!!.isEmpty())
        assertSame(GpuGenderSkip.CRASH_GUARD, Runtime().run().status.skip)

        // A new app version allows one new attempt, which clears the guard when it ends.
        val updated =
            GpuGenderAttempt(next.guard, GpuCompileCache(cacheDir()), compile = { "model" }, time = { 233_000_000L }, release = {})
        val retried = updated.run(sha, version + 1, 1217L, "automatic") { null }
        assertEquals("model", retried.model)
        assertFalse(marker().exists())
    }

    /** Stands for a native crash: nothing catches it in the attempt. */
    private class ProcessDied : VirtualMachineError()
}
