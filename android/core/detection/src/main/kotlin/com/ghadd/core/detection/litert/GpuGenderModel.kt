package com.ghadd.core.detection.litert

import com.ghadd.core.detection.GpuCompileCache
import com.ghadd.core.detection.GpuCrashGuard
import com.ghadd.core.detection.GpuGenderAttempt
import com.ghadd.core.detection.GpuModelAvailability
import com.ghadd.core.detection.ModelSpec
import com.ghadd.core.detection.ModelStore
import com.ghadd.core.detection.TensorInput
import java.io.Closeable
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * The gender encoder on the graphics chip, with its own body head, face head and fusion values
 * (decision 0057). It lives on one thread: [prepare] runs there, and each later run hops to it.
 * [close] closes the model and ends that thread.
 */
class GpuGenderModel internal constructor(
    internal val body: LiteRtGenderClassifier,
    internal val face: LiteRtFaceGenderClassifier,
    internal val fusion: ModelSpec.Fusion,
    private val input: TensorInput,
) : Closeable {
    /** One run on the graphics chip, in milliseconds. Set by [prepare]. */
    var runMillis: Long = 0L
        internal set

    /** Set once the caller of [prepare] owns this model: closing it then ends its thread. */
    private var thread: ExecutorService? = null

    /** One run in nanoseconds: a warm-up run, then the median of three (as decision 0039 times a GPU). */
    internal fun time(): Long = TensorRunner.timeGpuRun(body.encoder, input).also { runMillis = it / 1_000_000L }

    override fun close() {
        try {
            body.close()
            face.close()
        } finally {
            thread?.shutdown()
        }
    }

    companion object {
        /** The graphics backend [prepare] asks LiteRT for: LiteRT picks OpenCL, or OpenGL without it. */
        const val BACKEND = "automatic"

        /**
         * Tries the file `spec.gpu` names on the graphics chip: the crash guard, the file and its
         * hash, the compile with its cache in [cacheDir], the timing, the choice. Never on the
         * processor. Call it on [thread], a single thread made for this model; the model runs there
         * from then on. Slow: about 14 s on a Galaxy M31 with no cache.
         *
         * The result's model is set only when the shield should switch to it. Then the caller owns
         * it, and closing it ends [thread]. Otherwise the caller ends [thread].
         */
        fun prepare(
            store: ModelStore,
            spec: ModelSpec,
            defaultMillis: Long?,
            guard: GpuCrashGuard,
            cacheDir: File,
            versionCode: Long,
            thread: ExecutorService,
            log: (String) -> Unit = {},
        ): GpuGenderAttempt.Result<GpuGenderModel> {
            var found: GpuModelAvailability.Ready? = null
            val cache = GpuCompileCache(cacheDir)
            val attempt =
                GpuGenderAttempt(
                    guard = guard,
                    cache = cache,
                    compile = { open(found ?: error("no file"), cache, thread) },
                    time = { it.time() },
                    release = { it.close() },
                    log = log,
                )
            // The guard is keyed by the hash models.json names, so a tripped guard reads no file.
            val sha256 = spec.gpu?.sha256?.lowercase() ?: ""
            // One attempt at a time in this process. A service that restarts during a compile waits
            // for it to end; its marker would else look like a crash.
            val result =
                oneAtATime.withLock {
                    attempt.run(sha256, versionCode, defaultMillis, BACKEND) {
                        when (val file = store.findGpuModel(spec)) {
                            is GpuModelAvailability.Ready -> null.also { found = file }
                            is GpuModelAvailability.Missing -> file.reason
                        }
                    }
                }
            result.model?.thread = thread
            return result
        }

        private val oneAtATime = ReentrantLock()

        /** Compiles the file for the GPU alone, and gives both heads one runner and one input buffer. */
        private fun open(
            found: GpuModelAvailability.Ready,
            cache: GpuCompileCache,
            thread: ExecutorService,
        ): GpuGenderModel {
            val body = found.gpu.genderClassifier
            val face = found.gpu.faceGender
            val fusion = face.fusion ?: error("${ModelSpec.GPU}.${ModelSpec.FACE_GENDER} needs fusion")
            val key = found.gpu.sha256.lowercase()
            val gpu = GpuTensorRunner(found.file, GpuSerialization(cache.dir(key), key))
            val shared = SharedTensorRunner(ThreadBoundRunner(gpu, thread), users = 2)
            val input = TensorInput(body.inputType, body.inputSize)
            return try {
                GpuGenderModel(LiteRtGenderClassifier(body, shared, input), LiteRtFaceGenderClassifier(face, shared, input), fusion, input)
            } catch (e: RuntimeException) {
                gpu.close()
                throw e
            }
        }
    }
}
