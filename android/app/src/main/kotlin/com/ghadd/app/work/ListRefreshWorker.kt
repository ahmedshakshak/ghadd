package com.ghadd.app.work

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.ghadd.app.GhaddApp
import com.ghadd.core.data.RefreshOutcome
import java.util.concurrent.TimeUnit

/**
 * The refresh logic of [ListRefreshWorker], free of WorkManager so it is easy to test.
 * [refreshIfDue] is `BlocklistStore.refreshIfDue`; [onInstalled] tells a running VPN to reload.
 */
class ListRefreshRunner(
    private val refreshIfDue: suspend () -> Result<RefreshOutcome>?,
    private val onInstalled: () -> Unit,
) {
    /** Success when nothing was due or a set was installed. Retry on failure, up to [MAX_ATTEMPTS] runs. */
    suspend fun run(attempt: Int): ListenableWorker.Result {
        val outcome = refreshIfDue() ?: return ListenableWorker.Result.success()
        if (outcome.isSuccess) {
            onInstalled()
            return ListenableWorker.Result.success()
        }
        // The next periodic run tries again, so a long outage does not retry forever.
        return if (attempt + 1 >= MAX_ATTEMPTS) ListenableWorker.Result.success() else ListenableWorker.Result.retry()
    }

    companion object {
        const val MAX_ATTEMPTS = 4
    }
}

/** Refreshes the block lists once a day when the phone is online (decision 0023). */
class ListRefreshWorker
    @JvmOverloads
    constructor(
        context: Context,
        params: WorkerParameters,
        private val runner: ListRefreshRunner = (context.applicationContext as GhaddApp).container.listRefreshRunner,
    ) : CoroutineWorker(context, params) {
        override suspend fun doWork(): Result = runner.run(runAttemptCount)

        companion object {
            const val PERIODIC_NAME = "list-refresh"
            const val NOW_NAME = "list-refresh-now"
            private val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

            fun periodicRequest() = PeriodicWorkRequestBuilder<ListRefreshWorker>(24, TimeUnit.HOURS).setConstraints(online).build()

            /**
             * Runs as soon as the phone is online. Not expedited: on Android 11 an expedited request needs a
             * foreground service, which would add a notification and a Play declaration for one download.
             */
            fun immediateRequest() = OneTimeWorkRequestBuilder<ListRefreshWorker>().setConstraints(online).build()

            fun schedule(context: Context) {
                WorkManager
                    .getInstance(context)
                    .enqueueUniquePeriodicWork(PERIODIC_NAME, ExistingPeriodicWorkPolicy.KEEP, periodicRequest())
            }
        }
    }

/** Starts one list refresh as soon as the phone is online. Called when onboarding finishes. */
interface ListRefreshScheduler {
    fun refreshNow()
}

class WorkManagerListRefreshScheduler(
    private val context: Context,
) : ListRefreshScheduler {
    override fun refreshNow() {
        WorkManager
            .getInstance(context)
            .enqueueUniqueWork(ListRefreshWorker.NOW_NAME, ExistingWorkPolicy.KEEP, ListRefreshWorker.immediateRequest())
    }
}
