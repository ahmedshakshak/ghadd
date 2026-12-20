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
 * Decision 0057, amended: the default gender model's last measured run, kept in [file]. The shield
 * writes it at each start. The download job reads it, so it can decide while no shield runs.
 */
class GpuVerdictStore(
    private val file: File,
) {
    /** The last measured run in milliseconds, or null before the first measure. */
    fun read(): Long? =
        try {
            if (file.isFile) file.readText().trim().toLongOrNull() else null
        } catch (e: IOException) {
            null
        }

    /** Keeps [defaultMillis]. Null forgets the last measure. Returns false when the file cannot be written. */
    fun write(defaultMillis: Long?): Boolean =
        try {
            if (defaultMillis == null) {
                file.delete() || !file.exists()
            } else {
                file.parentFile?.mkdirs()
                val part = File(file.parentFile, "${file.name}.part")
                part.writeText(defaultMillis.toString())
                part.renameTo(file) || (file.delete() && part.renameTo(file))
            }
        } catch (e: IOException) {
            false
        }
}

/**
 * One attempt to run the gender model on the graphics chip (decision 0057). Plain logic around the
 * model runtime, so unit tests cover it: the crash guard, the timing and the choice.
 *
 * [R] is the opened model. [compile] opens the file on the graphics chip only and throws when it
 * cannot. [time] returns the nanoseconds of one run, after a warm-up run. [release] closes a model
 * the shield will not use.
 */
class GpuGenderAttempt<R : Any>(
    private val guard: GpuCrashGuard,
    private val compile: () -> R,
    private val time: (R) -> Long,
    private val release: (R) -> Unit,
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
            return skipped(GpuGenderSkip.CRASH_GUARD, "the last attempt for this file and app version did not end")
        }
        locate()?.let { return skipped(GpuGenderSkip.NO_FILE, it) }
        if (!guard.arm(sha256, versionCode)) return skipped(GpuGenderSkip.CRASH_GUARD, "cannot write the attempt marker")
        try {
            val opened =
                try {
                    compileAndTime()
                } catch (e: VirtualMachineError) {
                    throw e
                } catch (e: Throwable) {
                    return skipped(GpuGenderSkip.COMPILE_FAILED, "${e.javaClass.simpleName}: ${e.message}", backend)
                }
            val status =
                GenderModelStatus(
                    compileMillis = opened.compileNanos / NANOS_PER_MILLI,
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

    private fun compileAndTime(): Opened<R> {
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
        return Opened(model, compileNanos, runNanos)
    }

    private companion object {
        const val NANOS_PER_MILLI = 1_000_000L
    }
}
