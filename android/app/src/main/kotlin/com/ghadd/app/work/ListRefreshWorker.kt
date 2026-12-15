package com.ghadd.app.work

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.ghadd.app.GhaddApp
import com.ghadd.app.R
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

        /** Needed on Android 11, where expedited work runs as a foreground service. */
        override suspend fun getForegroundInfo(): ForegroundInfo {
            val manager = applicationContext.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    applicationContext.getString(R.string.refresh_channel_name),
                    NotificationManager.IMPORTANCE_LOW,
                ),
            )
            val notification =
                NotificationCompat
                    .Builder(applicationContext, CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.stat_sys_download)
                    .setContentTitle(applicationContext.getString(R.string.refresh_notification_title))
                    .setOngoing(true)
                    .build()
            return ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        }

        companion object {
            const val PERIODIC_NAME = "list-refresh"
            const val NOW_NAME = "list-refresh-now"
            private const val CHANNEL_ID = "list_refresh"
            private const val NOTIFICATION_ID = 2

            private val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

            fun periodicRequest() = PeriodicWorkRequestBuilder<ListRefreshWorker>(24, TimeUnit.HOURS).setConstraints(online).build()

            fun expeditedRequest() =
                OneTimeWorkRequestBuilder<ListRefreshWorker>()
                    .setConstraints(online)
                    .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                    .build()

            fun schedule(context: Context) {
                WorkManager
                    .getInstance(context)
                    .enqueueUniquePeriodicWork(PERIODIC_NAME, ExistingPeriodicWorkPolicy.KEEP, periodicRequest())
            }
        }
    }

/** Starts one list refresh at once. Called when onboarding finishes. */
interface ListRefreshScheduler {
    fun refreshNow()
}

class WorkManagerListRefreshScheduler(
    private val context: Context,
) : ListRefreshScheduler {
    override fun refreshNow() {
        WorkManager
            .getInstance(context)
            .enqueueUniqueWork(ListRefreshWorker.NOW_NAME, ExistingWorkPolicy.KEEP, ListRefreshWorker.expeditedRequest())
    }
}
