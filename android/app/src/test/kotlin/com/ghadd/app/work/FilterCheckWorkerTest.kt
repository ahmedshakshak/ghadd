package com.ghadd.app.work

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.TestListenableWorkerBuilder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34])
class FilterCheckWorkerTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `each run checks the filter`() =
        runTest {
            var checks = 0
            val worker =
                TestListenableWorkerBuilder<FilterCheckWorker>(context)
                    .setWorkerFactory(
                        object : WorkerFactory() {
                            override fun createWorker(
                                appContext: Context,
                                workerClassName: String,
                                workerParameters: WorkerParameters,
                            ): ListenableWorker = FilterCheckWorker(appContext, workerParameters) { checks++ }
                        },
                    ).build()
            assertEquals(ListenableWorker.Result.success(), worker.doWork())
            assertEquals(1, checks)
        }

    @Test
    fun `runs every 15 minutes without needing a network`() {
        val spec = FilterCheckWorker.request().workSpec
        assertEquals(TimeUnit.MINUTES.toMillis(15), spec.intervalDuration)
        assertEquals(NetworkType.NOT_REQUIRED, spec.constraints.requiredNetworkType)
    }

    @Test
    fun `scheduled exactly while the filter is wanted`() =
        runTest(UnconfinedTestDispatcher()) {
            val wanted = MutableStateFlow(false)
            val calls = mutableListOf<Boolean>()
            val job = FilterCheckScheduler(wanted) { calls += it }.start(backgroundScope)
            wanted.value = true
            wanted.value = true
            wanted.value = false
            assertEquals(listOf(false, true, false), calls)
            job.cancel()
        }
}
