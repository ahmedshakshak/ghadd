package com.ghadd.app.work

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.test.core.app.ApplicationProvider
import androidx.work.BackoffPolicy
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.TestListenableWorkerBuilder
import com.ghadd.feature.shield.GpuDownloadOutcome
import com.ghadd.feature.shield.GpuFileFetcher
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.shadows.ShadowNetworkCapabilities
import java.util.concurrent.TimeUnit

/** Decision 0057, amended: the job that downloads the graphics chip model on Wi-Fi only. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34])
class GpuModelWorkerTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val networks = ArrayList<Boolean>()

    private fun runner(outcome: GpuDownloadOutcome) =
        GpuModelRunner { unmetered, _ ->
            networks += unmetered
            outcome
        }

    private fun worker(
        runner: GpuModelRunner,
        attempt: Int = 0,
        network: Network? = null,
    ) = TestListenableWorkerBuilder<GpuModelWorker>(context)
        .setRunAttemptCount(attempt)
        .apply { if (network != null) setNetwork(network) }
        .setWorkerFactory(
            object : WorkerFactory() {
                override fun createWorker(
                    appContext: Context,
                    workerClassName: String,
                    workerParameters: WorkerParameters,
                ): ListenableWorker = GpuModelWorker(appContext, workerParameters, runner, OkHttpClient())
            },
        ).build()

    private fun network(
        id: Int,
        unmetered: Boolean,
    ): Network {
        val network = ShadowNetwork.newInstance(id)
        val capabilities = ShadowNetworkCapabilities.newInstance()
        shadowOf(
            capabilities,
        ).addTransportType(if (unmetered) NetworkCapabilities.TRANSPORT_WIFI else NetworkCapabilities.TRANSPORT_CELLULAR)
        if (unmetered) shadowOf(capabilities).addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        shadowOf(context.getSystemService(ConnectivityManager::class.java)).setNetworkCapabilities(network, capabilities)
        return network
    }

    @Test
    fun `only an unmetered network counts as wifi`() =
        runTest {
            worker(runner(GpuDownloadOutcome.DONE), network = network(1, unmetered = true)).doWork()
            worker(runner(GpuDownloadOutcome.RETRY), network = network(2, unmetered = false)).doWork()
            worker(runner(GpuDownloadOutcome.RETRY)).doWork()
            assertEquals("Wi-Fi, mobile data, no network", listOf(true, false, false), networks)
        }

    @Test
    fun `each outcome maps to a job result`() =
        runTest {
            assertEquals(ListenableWorker.Result.success(), worker(runner(GpuDownloadOutcome.DONE)).doWork())
            assertEquals(ListenableWorker.Result.retry(), worker(runner(GpuDownloadOutcome.RETRY)).doWork())
            assertEquals(ListenableWorker.Result.failure(), worker(runner(GpuDownloadOutcome.FAILED)).doWork())
            val last = GpuModelRunner.MAX_ATTEMPTS - 1
            assertEquals(
                "a long outage ends the job",
                ListenableWorker.Result.failure(),
                worker(runner(GpuDownloadOutcome.RETRY), last).doWork(),
            )
        }

    @Test
    fun `the request waits for an unmetered network and backs off`() {
        val spec = GpuModelWorker.request().workSpec
        assertFalse(spec.isPeriodic)
        assertEquals(NetworkType.UNMETERED, spec.constraints.requiredNetworkType)
        assertEquals(BackoffPolicy.EXPONENTIAL, spec.backoffPolicy)
        assertEquals(TimeUnit.MINUTES.toMillis(1), spec.backoffDelayDuration)
        assertFalse("no foreground service", spec.expedited)
    }

    @Test
    fun `a run with no network never fetches`() =
        runTest {
            var fetched = false
            val runner =
                GpuModelRunner { unmetered, fetcher: GpuFileFetcher ->
                    if (unmetered) fetched = true
                    GpuDownloadOutcome.RETRY
                }
            worker(runner).doWork()
            assertFalse(fetched)
        }
}
