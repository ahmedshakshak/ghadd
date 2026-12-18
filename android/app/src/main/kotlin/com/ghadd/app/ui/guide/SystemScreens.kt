package com.ghadd.app.ui.guide

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.os.bundleOf
import com.ghadd.feature.shield.GhaddAccessibilityService

/** The Android settings pages Ghadd opens (decision 0052). */
enum class SystemScreen {
    ACCESSIBILITY,
    APP_INFO,

    /**
     * The battery optimization list. Play allows the direct exemption prompt only for some kinds
     * of apps, so Ghadd opens the list and never declares `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` (0036).
     */
    BATTERY_OPTIMIZATION,

    /** Android's VPN list, where the user can make Ghadd the always-on VPN (decision 0038). */
    VPN,

    /** Network settings, where Private DNS is. */
    NETWORK,
}

/** Settings scrolls to the preference with this key and highlights it, where the phone supports it. */
const val EXTRA_FRAGMENT_ARG_KEY = ":settings:fragment_args_key"
const val EXTRA_SHOW_FRAGMENT_ARGS = ":settings:show_fragment_args"

/** Accessibility settings with Ghadd's row highlighted. AOSP keys that row by the service's flattened name. */
fun accessibilitySettingsIntent(context: Context): Intent {
    val key = ComponentName(context.packageName, GhaddAccessibilityService::class.java.name).flattenToString()
    return Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
        .putExtra(EXTRA_FRAGMENT_ARG_KEY, key)
        .putExtra(EXTRA_SHOW_FRAGMENT_ARGS, bundleOf(EXTRA_FRAGMENT_ARG_KEY to key))
}

/** The intents for [screen], best first. Each next one is the fallback. */
fun systemScreenIntents(
    context: Context,
    screen: SystemScreen,
): List<Intent> {
    val appInfo = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
    return when (screen) {
        SystemScreen.ACCESSIBILITY -> listOf(accessibilitySettingsIntent(context), Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        SystemScreen.APP_INFO -> listOf(appInfo, Intent(Settings.ACTION_SETTINGS))
        SystemScreen.BATTERY_OPTIMIZATION -> listOf(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS), appInfo)
        SystemScreen.VPN -> listOf(Intent(Settings.ACTION_VPN_SETTINGS), Intent(Settings.ACTION_WIRELESS_SETTINGS))
        SystemScreen.NETWORK -> listOf(Intent(Settings.ACTION_WIRELESS_SETTINGS), Intent(Settings.ACTION_SETTINGS))
    }
}

/** Opens [screen]. Some phones hide a page or refuse an intent, so the next one is tried. */
fun Context.openSystemScreen(screen: SystemScreen) {
    systemScreenIntents(this, screen).any { intent ->
        runCatching { startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
    }
}
