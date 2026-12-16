package com.ghadd.app.shield

import android.content.Context
import android.os.Build
import com.ghadd.app.data.AppPrefs
import com.ghadd.app.integration.ShieldStatus

/** What the shield v1 screens and the watchdog need (decisions 0035, 0036). Built once by `AppContainer`. */
class ShieldV1Container(
    context: Context,
    shieldStatus: ShieldStatus,
    appPrefs: AppPrefs,
) {
    private val appContext = context.applicationContext

    val wrongCoverLog: WrongCoverLog = SharedPreferencesWrongCoverLog(appContext)
    val batteryStatus: BatteryStatus = AndroidBatteryStatus(appContext)
    val diagnostics: DiagnosticsSource = DiagnosticsSource.SHIELD
    val oemBrand: OemBrand = OemBrand.from(Build.MANUFACTURER.orEmpty(), Build.BRAND.orEmpty())

    val watchdog =
        ShieldWatchdog(
            state = shieldStatus.state,
            enabledInSettings = { AccessibilityServiceSettings.isShieldEnabled(appContext) },
            notifier = AndroidShieldStoppedNotifier(appContext) { appPrefs.state.value.shieldDisclosureAccepted },
        )
}
