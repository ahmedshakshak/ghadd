package com.ghadd.app.integration

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.ghadd.app.R
import com.ghadd.feature.shield.ShieldState
import com.ghadd.feature.shield.pause.QuickPause
import com.ghadd.feature.vpn.NotificationAction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import com.ghadd.feature.shield.ShieldStatus as ShieldServiceStatus

/** The shield's button on the filter's notification. */
enum class ShieldButton { PAUSE, RESUME }

/** No button while the shield is off; Resume while the user paused it; else Pause 15 min. */
fun shieldButtonFor(state: ShieldState): ShieldButton? =
    when (state) {
        ShieldState.Disabled -> null
        is ShieldState.PausedByUser -> ShieldButton.RESUME
        else -> ShieldButton.PAUSE
    }

/** The shield's button for `VpnDependencies.notificationAction`. */
fun shieldNotificationAction(
    context: Context,
    state: Flow<ShieldState>,
): Flow<NotificationAction?> =
    state.map(::shieldButtonFor).distinctUntilChanged().map { button ->
        when (button) {
            null -> null
            ShieldButton.PAUSE ->
                NotificationAction(context.getString(R.string.notif_shield_pause), ShieldActionReceiver.intent(context, button))
            ShieldButton.RESUME ->
                NotificationAction(context.getString(R.string.notif_shield_resume), ShieldActionReceiver.intent(context, button))
        }
    }

/** Runs the shield's notification button. Not exported: only our own PendingIntents reach it. */
class ShieldActionReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        when (intent.action) {
            ACTION_PAUSE -> ShieldServiceStatus.pause(NOTIFICATION_PAUSE)
            ACTION_RESUME -> ShieldServiceStatus.resume()
        }
    }

    companion object {
        const val ACTION_PAUSE = "com.ghadd.app.SHIELD_PAUSE"
        const val ACTION_RESUME = "com.ghadd.app.SHIELD_RESUME"

        /** The same quick pause as the floating pause button (decision 0058). */
        val NOTIFICATION_PAUSE = QuickPause.DURATION

        fun intent(
            context: Context,
            button: ShieldButton,
        ): PendingIntent {
            val action = if (button == ShieldButton.PAUSE) ACTION_PAUSE else ACTION_RESUME
            val intent = Intent(context, ShieldActionReceiver::class.java).setAction(action)
            return PendingIntent.getBroadcast(context, action.hashCode(), intent, PendingIntent.FLAG_IMMUTABLE)
        }
    }
}
