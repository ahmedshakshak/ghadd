package com.ghadd.feature.vpn

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Brings the filter back after a reboot or an app update, when the user had it on (decision 0038).
 * Android allows a foreground service start from these two broadcasts. `LOCKED_BOOT_COMPLETED` is
 * not used: the settings and lists live in storage that opens only after the first unlock.
 */
class FilterRestoreReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED ->
                VpnController.restore(context, RestoreTrigger.BOOT)
        }
    }
}
