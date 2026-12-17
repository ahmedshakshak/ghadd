package com.ghadd.app.shield

import android.Manifest
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.ghadd.app.GhaddApp
import com.ghadd.app.MainActivity
import com.ghadd.app.R
import com.ghadd.core.data.LatinDigits
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch

/**
 * The "Report a miss" notification (decision 0046). While "Help improve detection" is on, a quiet
 * notification stays with one button. The button freezes the last minute at once; a second
 * notification then opens the reports screen, where the user adds a note and shares.
 * Without the notification permission nothing shows; Diagnostics has the same button.
 */
class DebugReportNotifier(
    context: Context,
) {
    /** Arabic keeps Latin digits (decision 0050). */
    private val context: Context = LatinDigits.wrap(context)

    private val manager = NotificationManagerCompat.from(context)

    fun start(
        enabled: StateFlow<Boolean>,
        scope: CoroutineScope,
    ) {
        enabled.onEach { on -> if (on) showOngoing() else cancelAll() }.launchIn(scope)
    }

    private fun showOngoing() {
        if (!canNotify()) return
        createChannel()
        val report =
            PendingIntent.getBroadcast(
                context,
                REQUEST_REPORT,
                Intent(context, DebugReportReceiver::class.java).setAction(DebugReportReceiver.ACTION_REPORT_MISS),
                PendingIntent.FLAG_IMMUTABLE,
            )
        val open = PendingIntent.getActivity(context, REQUEST_OPEN, MainActivity.reportsIntent(context), PendingIntent.FLAG_IMMUTABLE)
        val notification =
            NotificationCompat
                .Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_shield_stopped)
                .setContentTitle(context.getString(R.string.notif_reports_title))
                .setContentText(context.getString(R.string.notif_reports_text))
                .setStyle(NotificationCompat.BigTextStyle().bigText(context.getString(R.string.notif_reports_text)))
                .setContentIntent(open)
                .addAction(0, context.getString(R.string.reports_report_miss), report)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .build()
        notify(ONGOING_ID, notification)
    }

    /** After "Report a miss": the report is saved; a tap opens it to add a note or share. */
    fun showSaved() {
        if (!canNotify()) return
        createChannel()
        val open = PendingIntent.getActivity(context, REQUEST_OPEN, MainActivity.reportsIntent(context), PendingIntent.FLAG_IMMUTABLE)
        val notification =
            NotificationCompat
                .Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_shield_stopped)
                .setContentTitle(context.getString(R.string.notif_report_saved_title))
                .setContentText(context.getString(R.string.notif_report_saved_text))
                .setStyle(NotificationCompat.BigTextStyle().bigText(context.getString(R.string.notif_report_saved_text)))
                .setContentIntent(open)
                .setAutoCancel(true)
                .setSilent(true)
                .build()
        notify(SAVED_ID, notification)
    }

    private fun cancelAll() {
        manager.cancel(ONGOING_ID)
        manager.cancel(SAVED_ID)
    }

    private fun createChannel() {
        manager.createNotificationChannel(
            NotificationChannelCompat
                .Builder(CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_LOW)
                .setName(context.getString(R.string.notif_reports_channel))
                .build(),
        )
    }

    private fun notify(
        id: Int,
        notification: android.app.Notification,
    ) {
        try {
            manager.notify(id, notification)
        } catch (_: SecurityException) {
            // The permission was revoked between the check and the call.
        }
    }

    private fun canNotify(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    companion object {
        const val CHANNEL_ID = "ghadd_reports"
        const val ONGOING_ID = 0x6772
        const val SAVED_ID = 0x6773
        private const val REQUEST_REPORT = 10
        private const val REQUEST_OPEN = 11
    }
}

/** Runs "Report a miss" from the notification. Not exported: only our own PendingIntent reaches it. */
class DebugReportReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        if (intent.action != ACTION_REPORT_MISS) return
        val container = (context.applicationContext as GhaddApp).container
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
            try {
                if (container.debugReports.reportMiss() != null) container.debugReportNotifier.showSaved()
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val ACTION_REPORT_MISS = "com.ghadd.app.REPORT_MISS"
    }
}
