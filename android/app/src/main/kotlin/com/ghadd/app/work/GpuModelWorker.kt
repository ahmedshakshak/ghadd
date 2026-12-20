package com.ghadd.app.work

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.ghadd.app.GhaddApp
import com.ghadd.core.data.VerifiedDownload
import com.ghadd.feature.shield.GpuDownloadOutcome
import com.ghadd.feature.shield.GpuFileFetcher
import com.ghadd.feature.shield.GpuModelScheduler
import com.ghadd.feature.shield.ShieldStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * The logic of [GpuModelWorker], free of WorkManager so it is easy to test (decision 0057, amended).
 * [download] is `GpuModelDownloads.run` with the job's network.
 */
class GpuModelRunner(
    private val download: suspend (unmetered: Boolean, fetcher: GpuFileFetcher) -> GpuDownloadOutcome,
) {
    /**
     * Success when the file is in place or not needed. Retry on no Wi-Fi or a network error, up to
     * [MAX_ATTEMPTS] runs. Failure when trying again does not help; the next shield start asks again.
     */
    suspend fun run(
        attempt: Int,
        unmetered: Boolean,
        fetcher: GpuFileFetcher,
    ): ListenableWorker.Result =
        when (download(unmetered, fetcher)) {
            GpuDownloadOutcome.DONE -> ListenableWorker.Result.success()
            GpuDownloadOutcome.FAILED -> ListenableWorker.Result.failure()
            GpuDownloadOutcome.RETRY ->
                if (attempt + 1 >= MAX_ATTEMPTS) ListenableWorker.Result.failure() else ListenableWorker.Result.retry()
        }

    companion object {
        /** Runs of one job. With back-off from 1 minute that spans about 8 hours. */
        const val MAX_ATTEMPTS = 10
    }
}

/**
 * Downloads the graphics chip model on a slow phone, only on an unmetered network (decision 0057,
 * amended). Every request goes through the network WorkManager picked, so mobile data is never a
 * fallback. A lost Wi-Fi stops the job; WorkManager runs it again on the next unmetered network.
 */
class GpuModelWorker
    @JvmOverloads
    constructor(
        context: Context,
        params: WorkerParameters,
        private val runner: GpuModelRunner = (context.applicationContext as GhaddApp).container.gpuModelRunner,
        private val client: OkHttpClient = (context.applicationContext as GhaddApp).container.httpClient,
    ) : CoroutineWorker(context, params) {
        override suspend fun doWork(): Result {
            val network = network
            val unmetered =
                network != null &&
                    applicationContext
                        .getSystemService(ConnectivityManager::class.java)
                        .getNetworkCapabilities(network)
                        ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true
            val result = runner.run(runAttemptCount, unmetered, if (network != null) fetcher(network) else NO_FETCH)
            Log.i(TAG, "gpu model download run $runAttemptCount: unmetered $unmetered, ${ShieldStatus.gpuDownload.value}, $result")
            return result
        }

        private fun fetcher(network: Network): GpuFileFetcher {
            val bound =
                VerifiedDownload(
                    client
                        .newBuilder()
                        .socketFactory(network.socketFactory)
                        .dns { host -> network.getAllByName(host).toList() }
                        .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                        .build(),
                )
            return object : GpuFileFetcher {
                override suspend fun fetch(
                    url: HttpUrl,
                    target: File,
                    partial: File,
                    sha256: String,
                    size: Long,
                    onProgress: (Long) -> Unit,
                ) {
                    val job = currentCoroutineContext().job
                    // Blocking I/O. A stopped job ends at the next chunk; the part stays.
                    withContext(Dispatchers.IO) {
                        bound.fetch(url, target, partial, sha256, size) {
                            job.ensureActive()
                            onProgress(it)
                        }
                    }
                }
            }
        }

        companion object {
            const val NAME = "gpu-model-download"
            private const val TAG = "GhaddModels"
            private const val READ_TIMEOUT_SECONDS = 30L
            private const val BACKOFF_MINUTES = 1L

            /** No network: the run only decides, and never fetches. */
            private val NO_FETCH =
                object : GpuFileFetcher {
                    override suspend fun fetch(
                        url: HttpUrl,
                        target: File,
                        partial: File,
                        sha256: String,
                        size: Long,
                        onProgress: (Long) -> Unit,
                    ): Unit = throw IOException("no network")
                }

            private val unmetered = Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).build()

            /**
             * Waits for an unmetered network. Not expedited: on Android 11 that needs a foreground
             * service, a notification and a Play declaration.
             */
            fun request() =
                OneTimeWorkRequestBuilder<GpuModelWorker>()
                    .setConstraints(unmetered)
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_MINUTES, TimeUnit.MINUTES)
                    .build()
        }
    }

/** Queues [GpuModelWorker]. One job at a time: a queued or running one stays. */
class WorkManagerGpuModelScheduler(
    private val context: Context,
) : GpuModelScheduler {
    override fun request() {
        WorkManager.getInstance(context).enqueueUniqueWork(GpuModelWorker.NAME, ExistingWorkPolicy.KEEP, GpuModelWorker.request())
    }

    override fun cancel() {
        WorkManager.getInstance(context).cancelUniqueWork(GpuModelWorker.NAME)
    }
}
