package com.ghadd.core.detection

import com.ghadd.core.model.GenderModelStatus
import com.ghadd.core.model.GpuGenderChoice
import com.ghadd.core.model.GpuGenderSkip
import java.io.File
import java.io.IOException

/**
 * Decision 0057: a compile on the graphics chip can kill the whole process in native code, and
 * Android then restarts the accessibility service. [arm] writes a marker before an attempt and
 * [disarm] removes it when the attempt ends, good or bad. A marker still there at the next start
 * means the attempt killed the process: [tripped] is true and the shield keeps the default model.
 * A new app version or a new file hash allows one new attempt.
 */
class GpuCrashGuard(
    private val marker: File,
) {
    /** True when an attempt for this file and app version began and never ended. */
    fun tripped(
        sha256: String,
        versionCode: Long,
    ): Boolean =
        try {
            marker.isFile && marker.readText().trim() == line(sha256, versionCode)
        } catch (e: IOException) {
            false
        }

    /** Writes the marker. False when it cannot be written: then no attempt may start. */
    fun arm(
        sha256: String,
        versionCode: Long,
    ): Boolean =
        try {
            marker.parentFile?.mkdirs()
            marker.outputStream().use {
                it.write(line(sha256, versionCode).encodeToByteArray())
                // On disk before the compile starts: a driver fault can also restart the phone.
                it.fd.sync()
            }
            true
        } catch (e: IOException) {
            false
        }

    /** Removes the marker: the attempt ended. */
    fun disarm() {
        marker.delete()
    }

    private fun line(
        sha256: String,
        versionCode: Long,
    ): String = "${sha256.lowercase()} $versionCode"
}

/**
 * Where the model runtime keeps what it compiled for the graphics chip (decision 0057). Each model
 * has its own folder under [root], named by its key: the model file's sha256. So nothing here
 * depends on how the runtime names its files.
 */
class GpuCompileCache(
    private val root: File,
) {
    /** The folder the runtime saves to and loads from for [key]. */
    fun dir(key: String): File = File(root, key)

    /** Makes [key]'s folder and removes those of other models. True when saved files are there to load. */
    fun prepare(key: String): Boolean {
        dir(key).mkdirs()
        root.listFiles()?.filterNot { it.name == key }?.forEach { it.deleteRecursively() }
        return has(key)
    }

    fun has(key: String): Boolean = dir(key).walkTopDown().any { it.isFile && it.length() > 0L }

    /** Removes every saved file: a stale or corrupt cache must not be loaded again. */
    fun clear() {
        root.listFiles()?.forEach { it.deleteRecursively() }
    }
}

/**
 * One attempt to run the gender model on the graphics chip (decision 0057). Plain logic around the
 * model runtime, so unit tests cover it: the crash guard, the compile cache, the timing and the choice.
 *
 * [R] is the opened model. [compile] opens the file on the graphics chip only and throws when it
 * cannot. [time] returns the nanoseconds of one run, after a warm-up run. [release] closes a model
 * the shield will not use.
 */
class GpuGenderAttempt<R : Any>(
    private val guard: GpuCrashGuard,
    private val cache: GpuCompileCache,
    private val compile: () -> R,
    private val time: (R) -> Long,
    private val release: (R) -> Unit,
    private val log: (String) -> Unit = {},
    private val nanoTime: () -> Long = System::nanoTime,
) {
    /** [model] is set only when the shield should switch to it. The caller then owns it. */
    class Result<R>(
        val status: GenderModelStatus,
        val model: R?,
    )

    private class Opened<R>(
        val model: R,
        val compileNanos: Long,
        val runNanos: Long,
        val cacheHit: Boolean,
    )

    /**
     * [locate] finds the file and checks its hash; it returns the problem, or null when the file is
     * ready. It runs only on a slow phone with no tripped guard. [backend] names the graphics
     * backend [compile] asks for.
     */
    fun run(
        sha256: String,
        versionCode: Long,
        defaultMillis: Long?,
        backend: String,
        locate: () -> String?,
    ): Result<R> {
        fun skipped(
            skip: GpuGenderSkip,
            detail: String? = null,
            tried: String? = null,
        ) = Result<R>(
            GenderModelStatus(skip = skip, detail = GenderModelStatus.trimDetail(detail), defaultMillis = defaultMillis, backend = tried),
            null,
        )
        if (!GpuGenderChoice.shouldTry(defaultMillis)) return skipped(GpuGenderSkip.FAST_PHONE)
        if (guard.tripped(sha256, versionCode)) {
            // What it saved may be what killed the process.
            cache.clear()
            return skipped(GpuGenderSkip.CRASH_GUARD, "the last attempt for this file and app version did not end")
        }
        locate()?.let { return skipped(GpuGenderSkip.NO_FILE, it) }
        if (!guard.arm(sha256, versionCode)) return skipped(GpuGenderSkip.CRASH_GUARD, "cannot write the attempt marker")
        try {
            val opened =
                try {
                    open(sha256)
                } catch (e: VirtualMachineError) {
                    throw e
                } catch (e: Throwable) {
                    return skipped(GpuGenderSkip.COMPILE_FAILED, "${e.javaClass.simpleName}: ${e.message}", backend)
                }
            val status =
                GenderModelStatus(
                    compileMillis = opened.compileNanos / NANOS_PER_MILLI,
                    cacheHit = opened.cacheHit,
                    cacheSaved = cache.has(sha256),
                    runMillis = opened.runNanos / NANOS_PER_MILLI,
                    defaultMillis = defaultMillis,
                    backend = backend,
                )
            val skip = GpuGenderChoice.verdict(defaultMillis, compiled = true, gpuMillis = status.runMillis)
            if (skip != null) {
                release(opened.model)
                return Result(status.copy(skip = skip), null)
            }
            return Result(status.copy(gpu = true), opened.model)
        } finally {
            guard.disarm()
        }
    }

    /** Compiles and times. A failure with saved compile files deletes them and tries once more. */
    private fun open(key: String): Opened<R> {
        val hit = cache.prepare(key)
        return try {
            compileAndTime(hit)
        } catch (e: VirtualMachineError) {
            throw e
        } catch (e: Throwable) {
            if (!hit) throw e
            log("gender gpu variant: saved compile files do not load, compiling again: ${GenderModelStatus.trimDetail(e.message)}")
            cache.clear()
            cache.prepare(key)
            compileAndTime(hit = false)
        }
    }

    private fun compileAndTime(hit: Boolean): Opened<R> {
        val start = nanoTime()
        val model = compile()
        val compileNanos = nanoTime() - start
        val runNanos =
            try {
                time(model)
            } catch (e: Throwable) {
                release(model)
                throw e
            }
        return Opened(model, compileNanos, runNanos, hit)
    }

    private companion object {
        const val NANOS_PER_MILLI = 1_000_000L
    }
}
