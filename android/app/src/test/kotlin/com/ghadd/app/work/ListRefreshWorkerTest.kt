package com.ghadd.app.work

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.TestListenableWorkerBuilder
import com.ghadd.core.data.RefreshOutcome
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34])
class ListRefreshWorkerTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private var reloads = 0
    private val ok = Result.success(RefreshOutcome("2026-12-16T00:00:00Z", 5))

    private fun runner(result: Result<RefreshOutcome>?) = ListRefreshRunner({ result }, { reloads++ })

    private fun worker(
        runner: ListRefreshRunner,
        attempt: Int = 0,
    ) = TestListenableWorkerBuilder<ListRefreshWorker>(context)
        .setRunAttemptCount(attempt)
        .setWorkerFactory(
            object : WorkerFactory() {
                override fun createWorker(
                    appContext: Context,
                    workerClassName: String,
                    workerParameters: WorkerParameters,
                ): ListenableWorker = ListRefreshWorker(appContext, workerParameters, runner)
            },
        ).build()

    @Test
    fun `nothing due means success and no reload`() =
        runTest {
            assertEquals(ListenableWorker.Result.success(), worker(runner(null)).doWork())
            assertEquals(0, reloads)
        }

    @Test
    fun `new lists reload the running vpn`() =
        runTest {
            assertEquals(ListenableWorker.Result.success(), worker(runner(ok)).doWork())
            assertEquals(1, reloads)
        }

    @Test
    fun `failure retries without a reload`() =
        runTest {
            assertEquals(ListenableWorker.Result.retry(), worker(runner(Result.failure(java.io.IOException()))).doWork())
            assertEquals(0, reloads)
        }

    @Test
    fun `failure gives up after the last attempt`() =
        runTest {
            val last = ListRefreshRunner.MAX_ATTEMPTS - 1
            assertEquals(ListenableWorker.Result.success(), worker(runner(Result.failure(java.io.IOException())), last).doWork())
        }

    @Test
    fun `periodic request runs every 24 hours and needs a network`() {
        val spec = ListRefreshWorker.periodicRequest().workSpec
        assertEquals(TimeUnit.HOURS.toMillis(24), spec.intervalDuration)
        assertEquals(NetworkType.CONNECTED, spec.constraints.requiredNetworkType)
    }

    @Test
    fun `immediate request needs a network and is one-time`() {
        val spec = ListRefreshWorker.immediateRequest().workSpec
        assertFalse(spec.isPeriodic)
        assertEquals(NetworkType.CONNECTED, spec.constraints.requiredNetworkType)
    }
}
