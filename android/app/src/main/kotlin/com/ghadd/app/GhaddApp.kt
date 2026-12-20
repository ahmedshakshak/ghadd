package com.ghadd.app

import android.app.Application
import androidx.appcompat.app.AppCompatDelegate
import com.ghadd.app.data.darkAppearance
import com.ghadd.app.work.FilterCheckScheduler
import com.ghadd.app.work.ListRefreshWorker
import com.ghadd.core.data.SettingsRepository
import com.ghadd.core.dns.DnsEvent
import com.ghadd.feature.shield.AdHintSource
import com.ghadd.feature.shield.AdRulesProvider
import com.ghadd.feature.shield.GpuModelDownloads
import com.ghadd.feature.shield.ShieldHost
import com.ghadd.feature.shield.report.DebugReportStore
import com.ghadd.feature.vpn.RestoreTrigger
import com.ghadd.feature.vpn.VpnController
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * The app. It is also the shield's [ShieldHost]: the system creates the accessibility service,
 * which reads the app's single settings store and the filter's DNS events from here.
 * `coverProtectedScreens` comes from the stored settings (the interface default).
 */
class GhaddApp :
    Application(),
    ShieldHost {
    val container: AppContainer by lazy { AppContainer(this) }

    override val settingsRepository: SettingsRepository get() = container.settingsRepository

    /** Ad-domain lookups seen by the filter, as early hints for Smart Strict (decision 0027). */
    override val adHintSource: AdHintSource =
        object : AdHintSource {
            override val events: Flow<DnsEvent> get() = VpnController.events
        }

    /** Decision 0011 fallback: false only in a build that may not cover ads. */
    override val adCoverAllowed: Boolean get() = container.adCoverAllowed

    /** The `ad_rules.json` that came with the lists (decision 0034). The shield also reads its asset. */
    override val adRulesProviders: List<AdRulesProvider> =
        listOf(AdRulesProvider { container.blocklistStore.downloadedAdRules() })

    /** The Appearance choice from Settings. The floating pause button follows it (decision 0058). */
    override val darkAppearance: Flow<Boolean?> get() = container.appPrefs.darkAppearance()

    /** "Help improve detection" (decision 0046): the shield writes its rolling minute here while it is on. */
    override val debugReports: DebugReportStore get() = container.debugReports.store

    /** Decision 0060: a debug build can act as Android 13, to test the ad peek. */
    override val shieldApiLevel: Int get() = container.shieldApiLevel

    /** Decision 0057, amended: the Wi-Fi download of the graphics chip model on slow phones. */
    override val gpuModelDownloads: GpuModelDownloads get() = container.gpuModelDownloads

    /** Decision 0057, amended: a debug build can act as a slow phone, to test the download. */
    override val forceSlowGenderModel: Boolean get() = SlowPhoneOverride.isOn()

    override fun onCreate() {
        super.onCreate()
        // Before the first screen, so the stored look holds after a restart.
        AppCompatDelegate.setDefaultNightMode(container.appPrefs.state.value.themeChoice.nightMode)
        // Before anything else: Android can start the always-on VPN service right after boot.
        VpnController.configure(container.vpnDependencies)
        // Android may have killed the process with the filter on, and it does not restart the
        // service by itself (emulator report 2026-12-16). Bring it back, or say it stopped (0038).
        VpnController.restore(this, RestoreTrigger.BACKGROUND)
        ListRefreshWorker.schedule(this)
        val scope = MainScope()
        // Checks the filter while the user wants it on, since nothing else may start the process.
        FilterCheckScheduler(VpnController.intentStore(this).state.map { it.wanted }, FilterCheckScheduler.workManager(this))
            .start(scope)
        // Tells the user when the shield stopped without them (decision 0036).
        container.shieldV1.watchdog.start(scope)
        // Follows "Help improve detection"; off wipes the buffer and the reports (decision 0046).
        container.debugReports.start(scope)
        container.debugReportNotifier.start(container.debugReports.enabled, scope)
    }
}
