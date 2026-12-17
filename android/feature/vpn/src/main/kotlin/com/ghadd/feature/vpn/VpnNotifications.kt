package com.ghadd.feature.vpn

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.text.format.DateFormat
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.ghadd.core.data.LatinDigits
import java.util.Date

/** The persistent notification of [GhaddVpnService], and the notice that the filter stopped (decision 0038). */
internal class VpnNotifications(
    context: Context,
) {
    /** Arabic keeps Latin digits, also in the pause time (decision 0050). */
    private val context: Context = LatinDigits.wrap(context)

    fun createChannel() {
        val channel =
            NotificationChannelCompat
                .Builder(CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_LOW)
                .setName(context.getString(R.string.ghadd_vpn_channel_name))
                .setShowBadge(false)
                .build()
        NotificationManagerCompat.from(context).createNotificationChannel(channel)
    }

    /**
     * "Filter stopped. Tap to turn it back on." Calm and blame-free, like the shield's notice
     * (decision 0036). Tapping opens Ghadd; Home turns the filter back on when it can.
     */
    fun buildStopped(): Notification = buildStatus(R.string.ghadd_vpn_stopped_title, R.string.ghadd_vpn_stopped_text)

    private fun buildStatus(
        title: Int,
        body: Int,
    ): Notification {
        val text = context.getString(body)
        val builder =
            NotificationCompat
                .Builder(context, STATUS_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_ghadd_vpn)
                .setContentTitle(context.getString(title))
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
        openApp()?.let { builder.setContentIntent(it) }
        return builder.build()
    }

    /**
     * "Another VPN is on": the filter stays off and leaves that VPN alone (decision 0041). Tapping
     * opens Ghadd, where Start switches back.
     */
    fun buildOtherVpn(): Notification = buildStatus(R.string.ghadd_vpn_other_title, R.string.ghadd_vpn_other_text)

    /** Shows [buildStopped]. Without notification permission nothing is shown; Home still tells the truth. */
    fun showStopped() = showStatus(buildStopped())

    /** Shows [buildOtherVpn] in place of any "Filter stopped" notice: only one of them is true. */
    fun showOtherVpn() = showStatus(buildOtherVpn())

    private fun showStatus(notification: Notification) {
        if (!canNotify()) return
        val channel =
            NotificationChannelCompat
                .Builder(STATUS_CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_DEFAULT)
                .setName(context.getString(R.string.ghadd_vpn_status_channel_name))
                .build()
        val manager = NotificationManagerCompat.from(context)
        manager.createNotificationChannel(channel)
        try {
            manager.notify(STOPPED_NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
            // The permission was revoked between the check and the call.
        }
    }

    fun cancelStopped() {
        NotificationManagerCompat.from(context).cancel(STOPPED_NOTIFICATION_ID)
    }

    private fun canNotify(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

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
                val text =
                    state.untilMillis?.let {
                        context.getString(R.string.ghadd_vpn_paused_text, DateFormat.getTimeFormat(context).format(Date(it)))
                    } ?: context.getString(R.string.ghadd_vpn_paused_manual_text)
                builder
                    .setContentTitle(context.getString(R.string.ghadd_vpn_paused_title))
                    .setContentText(text)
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

        /** Default importance: the user believes the filter is on, so this one alerts once. */
        const val STATUS_CHANNEL_ID = "ghadd_vpn_status"

        /**
         * The "Filter stopped" and "Another VPN is on" notices. Not [NOTIFICATION_ID]: Android
         * cancels that one when the service record goes, which could race the notice.
         */
        const val STOPPED_NOTIFICATION_ID = 0x676A
    }
}
