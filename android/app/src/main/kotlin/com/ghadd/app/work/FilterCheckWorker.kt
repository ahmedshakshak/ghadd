package com.ghadd.app.work

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.ghadd.feature.vpn.RestoreTrigger
import com.ghadd.feature.vpn.VpnController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/**
 * Checks every 15 minutes, while the user wants the filter on, that it runs (decision 0038).
 * Android does not restart the VPN service after a kill or crash, and without the shield nothing
 * else starts Ghadd's process. The job starts it; [check] brings the filter back, or replaces a
 * stale "Filter is on" notification with "Filter stopped".
 */
class FilterCheckWorker
    @JvmOverloads
    constructor(
        context: Context,
        params: WorkerParameters,
        private val check: () -> Unit = { VpnController.restore(context, RestoreTrigger.BACKGROUND) },
    ) : CoroutineWorker(context, params) {
        override suspend fun doWork(): Result {
            check()
            return Result.success()
        }

        companion object {
            const val NAME = "filter-check"

            /** WorkManager's shortest period. No constraints: the check needs no network. */
            fun request() = PeriodicWorkRequestBuilder<FilterCheckWorker>(15, TimeUnit.MINUTES).build()
        }
    }

/** Keeps [FilterCheckWorker] scheduled exactly while the filter is wanted. */
class FilterCheckScheduler(
    private val wanted: Flow<Boolean>,
    private val setScheduled: (Boolean) -> Unit,
) {
    fun start(scope: CoroutineScope): Job = scope.launch { wanted.distinctUntilChanged().collect(setScheduled) }

    companion object {
        fun workManager(context: Context): (Boolean) -> Unit =
            { on ->
                val work = WorkManager.getInstance(context)
                if (on) {
                    work.enqueueUniquePeriodicWork(FilterCheckWorker.NAME, ExistingPeriodicWorkPolicy.KEEP, FilterCheckWorker.request())
                } else {
                    work.cancelUniqueWork(FilterCheckWorker.NAME)
                }
            }
    }
}
