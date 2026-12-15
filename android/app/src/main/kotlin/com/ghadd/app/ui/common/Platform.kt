package com.ghadd.app.ui.common

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.net.VpnService
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext

/**
 * Returns a function that asks for the system VPN permission (`VpnService.prepare`) and reports
 * the result. If the permission is already granted, [onResult] gets true at once.
 */
@Composable
fun rememberVpnPermissionRequester(onResult: (Boolean) -> Unit): () -> Unit {
    val context = LocalContext.current
    val latest = rememberUpdatedState(onResult)
    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            latest.value(it.resultCode == Activity.RESULT_OK)
        }
    return remember(context, launcher) {
        {
            val intent = VpnService.prepare(context)
            if (intent == null) latest.value(true) else launcher.launch(intent)
        }
    }
}

fun Context.openAccessibilitySettings() = startSafely(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))

fun Context.openNetworkSettings() = startSafely(Intent(Settings.ACTION_WIRELESS_SETTINGS))

fun Context.openUrl(url: String) = startSafely(Intent(Intent.ACTION_VIEW, Uri.parse(url)))

private fun Context.startSafely(intent: Intent) {
    try {
        startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
        // No app can handle it; do nothing.
    }
}
