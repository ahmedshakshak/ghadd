package com.ghadd.feature.vpn

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.text.format.DateFormat
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import java.util.Date

/** The persistent notification of [GhaddVpnService]. */
internal class VpnNotifications(
    private val context: Context,
) {
    fun createChannel() {
        val channel =
            NotificationChannelCompat
                .Builder(CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_LOW)
                .setName(context.getString(R.string.ghadd_vpn_channel_name))
                .setShowBadge(false)
                .build()
        NotificationManagerCompat.from(context).createNotificationChannel(channel)
    }

    fun build(
        state: VpnState,
        extra: NotificationAction? = null,
    ): Notification {
        val builder =
            NotificationCompat
                .Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_ghadd_vpn)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        openApp()?.let { builder.setContentIntent(it) }
        when (state) {
            is VpnState.Paused -> {
                val until = DateFormat.getTimeFormat(context).format(Date(state.untilMillis))
                builder
                    .setContentTitle(context.getString(R.string.ghadd_vpn_paused_title))
                    .setContentText(context.getString(R.string.ghadd_vpn_paused_text, until))
                    .addAction(0, context.getString(R.string.ghadd_vpn_action_resume), action(GhaddVpnService.ACTION_RESUME))
            }
            else -> {
                val text =
                    when {
                        state is VpnState.Running && state.privateDnsHostname != null -> R.string.ghadd_vpn_private_dns_warning
                        state is VpnState.Running && state.listsLoaded == 0 -> R.string.ghadd_vpn_running_first_run
                        else -> R.string.ghadd_vpn_running_text
                    }
                builder
                    .setContentTitle(context.getString(R.string.ghadd_vpn_running_title))
                    .setContentText(context.getString(text))
                    .addAction(0, context.getString(R.string.ghadd_vpn_action_pause), action(GhaddVpnService.ACTION_PAUSE))
            }
        }
        extra?.let { builder.addAction(0, it.title, it.intent) }
        return builder.build()
    }

    /** Replaces the shown notification. Without notification permission Android hides it; the service keeps running. */
    fun update(
        state: VpnState,
        extra: NotificationAction? = null,
    ) {
        context.getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, build(state, extra))
    }

    private fun action(name: String): PendingIntent =
        PendingIntent.getService(
            context,
            name.hashCode(),
            GhaddVpnService.intent(context, name),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    private fun openApp(): PendingIntent? {
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return null
        return PendingIntent.getActivity(context, 0, launch, PendingIntent.FLAG_IMMUTABLE)
    }

    companion object {
        const val CHANNEL_ID = "ghadd_vpn"
        const val NOTIFICATION_ID = 0x6768
    }
}
