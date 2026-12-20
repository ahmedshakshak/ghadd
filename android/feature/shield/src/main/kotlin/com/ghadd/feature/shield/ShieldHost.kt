package com.ghadd.feature.shield

import android.os.Build
import com.ghadd.core.data.SettingsRepository
import com.ghadd.core.dns.DnsEvent
import com.ghadd.feature.shield.report.DebugReportStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/**
 * DNS filter decisions for Smart Strict (decision 0009). The app wires this to `feature:vpn`'s
 * event bus; the shield never depends on `feature:vpn`. Only events with [DnsEvent.isAd] are used,
 * and only as hints: cached lookups never arrive (decision 0004).
 */
interface AdHintSource {
    val events: Flow<DnsEvent>

    companion object {
        /** No DNS filter running, or no hints wanted. */
        val NONE: AdHintSource =
            object : AdHintSource {
                override val events: Flow<DnsEvent> = emptyFlow()
            }
    }
}

/**
 * What the shield needs from the app. The app's `Application` class implements it; the system
 * creates [GhaddAccessibilityService], which reads its dependencies from here.
 */
interface ShieldHost {
    /** The app's single settings store. A second DataStore on the same file would fail. */
    val settingsRepository: SettingsRepository

    val adHintSource: AdHintSource get() = AdHintSource.NONE

    /**
     * False in a build that may not cover ads (decision 0011 fallback). Ad signals then only make the
     * shield check sooner, and Hide people stays on.
     */
    val adCoverAllowed: Boolean get() = true

    /**
     * Cover screens that block screenshots (`FLAG_SECURE`), such as banking apps and DRM video,
     * instead of leaving them alone (decision 0005). Reads `FilterSettings.coverProtectedScreens`,
     * which is off by default.
     */
    val coverProtectedScreens: Flow<Boolean>
        get() = settingsRepository.settings.map { it?.coverProtectedScreens == true }.distinctUntilChanged()

    /**
     * Downloaded `ad_rules.json` files, if any. The bundled asset is always tried too; the highest
     * readable `version` wins (decision 0036).
     */
    val adRulesProviders: List<AdRulesProvider> get() = emptyList()

    /**
     * Ghadd's own Appearance choice (decision 0045, amended): true for Dark, false for Light, null to
     * follow the phone. The floating pause button follows it (decision 0058).
     */
    val darkAppearance: Flow<Boolean?> get() = flowOf(null)

    /**
     * "Help improve detection" (decision 0046): the rolling buffer and the saved reports, or null when
     * the app offers none. The shield writes into it while [DebugReportStore.enabled] is true.
     */
    val debugReports: DebugReportStore? get() = null

    /**
     * The Android version the shield acts for: `Build.VERSION.SDK_INT`. Decision 0060: a debug build
     * can act as Android 13, to test the ad peek on a newer emulator. Release builds never do.
     */
    val shieldApiLevel: Int get() = Build.VERSION.SDK_INT

    /**
     * Decision 0057, amended: the Wi-Fi download of the graphics chip model on slow phones. Null when
     * the app offers none: the shield then uses the file only if the app carries it.
     */
    val gpuModelDownloads: GpuModelDownloads? get() = null

    /**
     * Decision 0057, amended: true makes the graphics chip steps treat the default gender model as
     * slow, to test the download on a fast phone. Debug builds only; light mode still reads the real time.
     */
    val forceSlowGenderModel: Boolean get() = false
}
