package com.ghadd.app.ui.common

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat

/**
 * Returns a function that starts the VPN setup. On Android 13+ it first asks for the notification
 * permission, because the filter runs as a foreground service with a notification. A refusal does not
 * stop the setup. Then it asks for the system VPN permission (`VpnService.prepare`) and reports the
 * result. If the permission is already granted, [onResult] gets true at once.
 */
@Composable
fun rememberVpnPermissionRequester(onResult: (Boolean) -> Unit): () -> Unit {
    val context = LocalContext.current
    val latest = rememberUpdatedState(onResult)
    val vpnLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            latest.value(it.resultCode == Activity.RESULT_OK)
        }
    val askVpn =
        rememberUpdatedState {
            val intent = VpnService.prepare(context)
            if (intent == null) latest.value(true) else vpnLauncher.launch(intent)
        }
    val notificationLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { askVpn.value() }
    return remember(context, notificationLauncher) {
        {
            if (needsNotificationPermission(context)) {
                notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                askVpn.value()
            }
        }
    }
}

private fun needsNotificationPermission(context: Context): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED

fun Context.openAccessibilitySettings() = startSafely(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))

fun Context.openNetworkSettings() = startSafely(Intent(Settings.ACTION_WIRELESS_SETTINGS))

/** Android's VPN list, where the user can make Ghadd the always-on VPN (decision 0038). */
fun Context.openVpnSettings() = startSafely(Intent(Settings.ACTION_VPN_SETTINGS))

fun Context.openUrl(url: String) = startSafely(Intent(Intent.ACTION_VIEW, Uri.parse(url)))

private fun Context.startSafely(intent: Intent) {
    try {
        startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
        // No app can handle it; do nothing.
    }
}
