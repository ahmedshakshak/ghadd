package com.ghadd.feature.shield

import android.content.Context
import com.ghadd.core.data.VerifiedDownload
import com.ghadd.core.detection.GpuCrashGuard
import com.ghadd.core.detection.GpuVerdictStore
import com.ghadd.core.detection.ModelSpec
import com.ghadd.core.detection.ModelStore
import com.ghadd.core.model.GenderModelStatus
import com.ghadd.core.model.GpuDownloadChoice
import com.ghadd.core.model.GpuDownloadPhase
import com.ghadd.core.model.GpuDownloadStatus
import com.ghadd.core.model.GpuGenderChoice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.File
import java.io.IOException

/** Queues the Wi-Fi download job (decision 0057, amended). The app does it with WorkManager. */
interface GpuModelScheduler {
    /** Queues one download that waits for an unmetered network. A queued or running one stays. */
    fun request()

    /** Drops a queued download. */
    fun cancel()
}

/**
 * Downloads one checked file: [VerifiedDownload.fetch] on the job's network in the app, a fake in
 * tests. A cancelled job must end it.
 */
interface GpuFileFetcher {
    suspend fun fetch(
        url: HttpUrl,
        target: File,
        partial: File,
        sha256: String,
        size: Long,
        onProgress: (Long) -> Unit,
    )
}

/** How one run of the download job ended. */
enum class GpuDownloadOutcome {
    /** Nothing to do, or the file is in place. */
    DONE,

    /** Try again later: no Wi-Fi, or a network error. */
    RETRY,

    /** Trying again does not help: the file is not in the release, or its bytes are wrong. */
    FAILED,
}

/**
 * Decision 0057, amended: the gender model for the graphics chip is not in the app. Slow phones
 * download it on Wi-Fi, from the models release the build pins.
 *
 * The shield calls [onShieldStart] once it measured the default model. That keeps the verdict, so
 * the job can decide with no shield running. On a slow phone with a missing file it queues the job.
 * The job calls [run]. A file in place counts up [ShieldStatus.gpuModelsLanded], and a waiting
 * shield tries it at once.
 *
 * The bundled `models.json` is the source of truth: its `gpu` section gives the name, sha256 and size.
 */
class GpuModelDownloads internal constructor(
    private val store: ModelStore,
    private val verdicts: GpuVerdictStore,
    private val guard: GpuCrashGuard,
    private val versionCode: Long,
    /** The release folder: the asset's URL is this plus the file name. */
    private val baseUrl: HttpUrl,
    private val scheduler: GpuModelScheduler?,
    private val status: StateFlow<GpuDownloadStatus?> = ShieldStatus.gpuDownload,
    private val publish: (GpuDownloadStatus) -> Unit = ShieldStatus::setGpuDownload,
    private val landedCount: StateFlow<Int> = ShieldStatus.gpuModelsLanded,
    private val landed: () -> Unit = ShieldStatus::gpuModelLanded,
) {
    /**
     * The shield measured the default model: [defaultMillis], or null when it could not. Keeps the
     * verdict and cleans up old files. A fast phone drops a queued download.
     *
     * Returns a count to pass to [awaitFile] when the shield must wait for a download, or null.
     * The cheap check here reads no byte; the shield's attempt checks the hash.
     */
    internal fun onShieldStart(defaultMillis: Long?): Int? {
        val seen = landedCount.value
        verdicts.write(defaultMillis)
        val gpu = usableGpu()
        store.cleanUpGpu(gpu)
        val slow = GpuGenderChoice.shouldTry(defaultMillis)
        val decision =
            GpuDownloadChoice.decide(
                defaultMillis = defaultMillis,
                gpuSection = gpu != null,
                fileReady = slow && gpu != null && store.hasGpuModel(gpu),
                guardTripped = slow && gpu != null && guard.tripped(gpu.sha256, versionCode),
                // The job checks the network. Here every missing file waits for it.
                unmetered = false,
            )
        if (decision != GpuDownloadChoice.Decision.WAIT_FOR_WIFI) {
            if (!slow) scheduler?.cancel()
            publish(GpuDownloadChoice.status(decision, gpu?.size))
            return null
        }
        // A running job keeps its progress on screen.
        if (status.value?.phase != GpuDownloadPhase.DOWNLOADING) publish(GpuDownloadChoice.status(decision, gpu?.size))
        scheduler?.request()
        return seen
    }

    /** Returns once the job put a file in place after [seen], as [onShieldStart] returned it. */
    internal suspend fun awaitFile(seen: Int) {
        landedCount.first { it > seen }
    }

    /**
     * One run of the download job. [unmetered]: the job's network is Wi-Fi or another unmetered
     * network. [fetcher] must use that network only. Never downloads on mobile data.
     */
    suspend fun run(
        unmetered: Boolean,
        fetcher: GpuFileFetcher,
    ): GpuDownloadOutcome {
        val gpu = usableGpu()
        store.cleanUpGpu(gpu)
        val millis = verdicts.read()
        val slow = GpuGenderChoice.shouldTry(millis)
        val bundled = slow && gpu != null && store.bundlesGpuModel(gpu)
        val decision =
            GpuDownloadChoice.decide(
                defaultMillis = millis,
                gpuSection = gpu != null,
                // Reads the whole file, so only on a slow phone that may need it.
                fileReady = slow && gpu != null && (bundled || store.checkDownloadedGpu(gpu) == null),
                guardTripped = slow && gpu != null && guard.tripped(gpu.sha256, versionCode),
                unmetered = unmetered,
            )
        if (decision != GpuDownloadChoice.Decision.DOWNLOAD || gpu == null) {
            publish(GpuDownloadChoice.status(decision, gpu?.size).let { if (bundled) it.copy(reason = BUNDLED) else it })
            return if (decision == GpuDownloadChoice.Decision.WAIT_FOR_WIFI) GpuDownloadOutcome.RETRY else GpuDownloadOutcome.DONE
        }
        val size = gpu.size ?: return GpuDownloadOutcome.DONE
        val partial = store.gpuPartialFile(gpu)
        val start = if (partial.isFile) partial.length().coerceAtMost(size) else 0L
        publish(GpuDownloadStatus(GpuDownloadPhase.DOWNLOADING, bytes = start, size = size))
        var shown = start
        return try {
            fetcher.fetch(baseUrl.newBuilder().addPathSegment(gpu.file).build(), store.gpuFile(gpu), partial, gpu.sha256, size) { bytes ->
                if (bytes - shown >= PROGRESS_STEP_BYTES || bytes == size) {
                    shown = bytes
                    publish(GpuDownloadStatus(GpuDownloadPhase.DOWNLOADING, bytes = bytes, size = size))
                }
            }
            publish(GpuDownloadStatus(GpuDownloadPhase.DOWNLOADED, size = size))
            landed()
            GpuDownloadOutcome.DONE
        } catch (e: CancellationException) {
            // The job stopped: most often the Wi-Fi went away. The part stays for the next run.
            publish(GpuDownloadStatus(GpuDownloadPhase.WAITING_FOR_WIFI, size = size))
            throw e
        } catch (e: VerifiedDownload.NotFound) {
            failed(e, size)
            GpuDownloadOutcome.FAILED
        } catch (e: VerifiedDownload.CheckFailed) {
            failed(e, size)
            GpuDownloadOutcome.FAILED
        } catch (e: IOException) {
            failed(e, size)
            GpuDownloadOutcome.RETRY
        }
    }

    /** The bundled `gpu` section, when the app can download its file: it needs a size. */
    private fun usableGpu(): ModelSpec.Gpu? = store.bundledSpec()?.gpu?.takeIf { it.size != null }

    private fun failed(
        e: IOException,
        size: Long,
    ) {
        val reason = GenderModelStatus.trimDetail(e.message ?: e.javaClass.simpleName)
        publish(GpuDownloadStatus(GpuDownloadPhase.FAILED, size = size, reason = reason))
    }

    companion object {
        /** Progress is published at most once per this many bytes. */
        internal const val PROGRESS_STEP_BYTES = 512L * 1024L

        /** The reason a local test build shows: the file is in the app. */
        internal const val BUNDLED = "in the app"

        /** The crash guard's marker and the verdict, in the no-backup files folder. */
        internal const val ATTEMPT_MARKER = "gpu-gender-attempt"
        internal const val VERDICT_FILE = "gpu-gender-verdict"

        /**
         * The app's instance. [baseUrl]: the models release folder the build pins, ending in "/".
         * [versionCode]: the app's, for the crash guard.
         */
        fun create(
            context: Context,
            baseUrl: String,
            versionCode: Long,
            scheduler: GpuModelScheduler?,
        ): GpuModelDownloads {
            val app = context.applicationContext
            return GpuModelDownloads(
                store = ModelStore.create(app),
                verdicts = GpuVerdictStore(File(app.noBackupFilesDir, VERDICT_FILE)),
                guard = GpuCrashGuard(File(app.noBackupFilesDir, ATTEMPT_MARKER)),
                versionCode = versionCode,
                baseUrl = baseUrl.toHttpUrl(),
                scheduler = scheduler,
            )
        }
    }
}
