package com.ghadd.app.shield

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.ghadd.app.MainActivity
import com.ghadd.app.R
import com.ghadd.app.ui.guide.accessibilitySettingsIntent
import com.ghadd.core.data.LatinDigits

/**
 * A calm, blame-free notice that the shield stopped (decision 0036). Tapping it opens Android's
 * accessibility settings, the one place the shield can be switched back on. Its button opens the
 * "Keep the shield running" screen. Before the user agreed to the shield disclosure, a tap opens
 * that screen instead, which shows the disclosure first (decision 0040).
 */
class AndroidShieldStoppedNotifier(
    context: Context,
    private val shieldDisclosureAccepted: () -> Boolean,
) : ShieldStoppedNotifier {
    /** Arabic keeps Latin digits (decision 0050). */
    private val context: Context = LatinDigits.wrap(context)

    private val manager = NotificationManagerCompat.from(context)

    override fun show() {
        if (!canNotify()) return
        val channel =
            NotificationChannelCompat
                .Builder(CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_DEFAULT)
                .setName(context.getString(R.string.notif_shield_channel))
                .build()
        manager.createNotificationChannel(channel)
        val settings =
            if (shieldDisclosureAccepted()) {
                PendingIntent.getActivity(
                    context,
                    REQUEST_SETTINGS,
                    accessibilitySettingsIntent(context).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    PendingIntent.FLAG_IMMUTABLE,
                )
            } else {
                PendingIntent.getActivity(
                    context,
                    REQUEST_KEEP_RUNNING,
                    MainActivity.keepRunningIntent(context),
                    PendingIntent.FLAG_IMMUTABLE,
                )
            }
        val keepRunning =
            PendingIntent.getActivity(
                context,
                REQUEST_KEEP_RUNNING,
                MainActivity.keepRunningIntent(context),
                PendingIntent.FLAG_IMMUTABLE,
            )
        val notification =
            NotificationCompat
                .Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_shield_stopped)
                .setContentTitle(context.getString(R.string.notif_shield_stopped_title))
                .setContentText(context.getString(R.string.notif_shield_stopped_text))
                .setStyle(NotificationCompat.BigTextStyle().bigText(context.getString(R.string.notif_shield_stopped_text)))
                .setContentIntent(settings)
                .addAction(0, context.getString(R.string.notif_shield_keep_running), keepRunning)
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .build()
        try {
            manager.notify(NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
            // The permission was revoked between the check and the call.
        }
    }

    override fun cancel() {
        manager.cancel(NOTIFICATION_ID)
    }

    private fun canNotify(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    companion object {
        const val CHANNEL_ID = "ghadd_shield"
        const val NOTIFICATION_ID = 0x6769
        private const val REQUEST_SETTINGS = 1
        private const val REQUEST_KEEP_RUNNING = 2
    }
}
