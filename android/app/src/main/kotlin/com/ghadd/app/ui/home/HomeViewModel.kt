package com.ghadd.app.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ghadd.app.data.AppEntry
import com.ghadd.app.data.AppPrefs
import com.ghadd.app.data.InstalledApps
import com.ghadd.app.data.ListCatalog
import com.ghadd.app.data.SettingsStore
import com.ghadd.app.integration.COVER_FIRST_MIN_SDK
import com.ghadd.app.integration.PrivateDnsMode
import com.ghadd.app.integration.ProtectionController
import com.ghadd.app.integration.ShieldStatus
import com.ghadd.app.integration.SystemEnvironment
import com.ghadd.app.integration.VpnDetails
import com.ghadd.app.integration.VpnState
import com.ghadd.app.shield.InMemoryWrongCoverLog
import com.ghadd.app.shield.WrongCoverLog
import com.ghadd.app.ui.common.Disclosure
import com.ghadd.app.ui.common.DisclosureGate
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.ShieldMode
import com.ghadd.feature.shield.ShieldState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.Duration

enum class HomeWarning { FILTER_STOPPED, OTHER_VPN, PRIVATE_DNS, OLD_ANDROID, NO_LISTS }

data class HomeUiState(
    val vpnState: VpnState = VpnState.STOPPED,
    val vpnDetails: VpnDetails = VpnDetails(),
    val shield: ShieldState = ShieldState.Disabled,
    /** The last app the shield watched, for "allow this app". Null when unknown or not a launcher app. */
    val lastApp: AppEntry? = null,
    val settings: FilterSettings? = null,
    /** `generatedAt` of the installed lists, or null before the first download. */
    val listsGeneratedAt: String? = null,
    val refreshing: Boolean = false,
    val refreshFailed: Boolean = false,
    val warnings: Set<HomeWarning> = emptySet(),
) {
    /** True while the accessibility service runs, paused or not. */
    val shieldEnabled: Boolean get() = shield !is ShieldState.Disabled

    /** True when the shield already ignores [lastApp]. */
    val lastAppAllowed: Boolean get() = lastApp != null && settings?.shieldAllowlist.orEmpty().contains(lastApp.packageName)

    /** The filter runs but Android could still kill it: suggest always-on VPN (decision 0038). */
    val suggestAlwaysOn: Boolean get() = vpnState == VpnState.RUNNING && vpnDetails.alwaysOn == false
}

class HomeViewModel(
    private val settings: SettingsStore,
    private val protection: ProtectionController,
    private val shield: ShieldStatus,
    private val catalog: ListCatalog,
    private val environment: SystemEnvironment,
    private val apps: InstalledApps,
    prefs: AppPrefs,
    private val wrongCovers: WrongCoverLog = InMemoryWrongCoverLog(),
) : ViewModel() {
    /** Start and "Accessibility settings" go through the disclosures first (decisions 0026, 0040). */
    val disclosures = DisclosureGate(prefs)

    private data class Env(
        val privateDns: PrivateDnsMode,
        val otherVpn: Boolean,
    )

    private data class Lists(
        val generatedAt: String? = null,
        val refreshing: Boolean = false,
        val failed: Boolean = false,
    )

    private val env = MutableStateFlow(readEnv())
    private val lists = MutableStateFlow(Lists())

    // Only launcher apps can go on the allowlist (decision 0026), so others get no quick action.
    @OptIn(ExperimentalCoroutinesApi::class)
    private val lastApp: Flow<AppEntry?> =
        shield.lastApp.mapLatest { pkg -> pkg?.let { apps.launchable().firstOrNull { app -> app.packageName == it } } }

    val state: StateFlow<HomeUiState> =
        combine(
            settings.settings,
            combine(protection.vpnState, protection.vpnDetails, ::Pair),
            combine(shield.state, lastApp, ::Pair),
            env,
            lists,
        ) { s, (vpn, details), (shieldState, last), e, l ->
            HomeUiState(
                vpnState = vpn,
                vpnDetails = details,
                shield = shieldState,
                lastApp = last,
                settings = s,
                listsGeneratedAt = l.generatedAt,
                refreshing = l.refreshing,
                refreshFailed = l.failed,
                warnings = warnings(s, vpn, details, e),
            )
        }.stateIn(viewModelScope, SharingStarted.Eagerly, HomeUiState())

    init {
        refresh()
    }

    /**
     * Re-reads the phone's state. Call when the screen comes back to the foreground. Also brings
     * the filter back if Android stopped it while the user wanted it on (decision 0038).
     */
    fun refresh() {
        protection.restoreIfWanted()
        env.value = readEnv()
        viewModelScope.launch {
            val manifest = catalog.manifest()
            lists.update { it.copy(generatedAt = manifest?.generatedAt) }
        }
    }

    fun stopProtection() = protection.stopVpn()

    fun resumeProtection() = protection.resumeVpn()

    /** Start: the VPN disclosure if not agreed yet, then the system VPN prompt. */
    fun requestStart() = disclosures.request(Disclosure.VPN)

    /** "Accessibility settings": the shield disclosure if not agreed yet, then the settings. */
    fun requestShieldSettings() = disclosures.request(Disclosure.SHIELD)

    /** Call after the system VPN prompt returned OK. */
    fun startProtection() = protection.startVpn()

    /** Pauses the shield for [duration], or until [resumeShield] when it is null. */
    fun pauseShield(duration: Duration?) = shield.pause(duration)

    fun resumeShield() = shield.resume()

    /** Adds the last app to the shield allowlist, or takes it off again with [allowed] false. */
    fun setLastAppAllowed(allowed: Boolean) {
        val app = state.value.lastApp ?: return
        viewModelScope.launch {
            settings.update {
                it.copy(shieldAllowlist = if (allowed) it.shieldAllowlist + app.packageName else it.shieldAllowlist - app.packageName)
            }
        }
    }

    /** "This was wrong" for the last app: a local count only (decision 0036). */
    fun reportWrongCover() {
        state.value.lastApp?.let { wrongCovers.record(it.packageName) }
    }

    fun updateListsNow() {
        viewModelScope.launch {
            lists.update { it.copy(refreshing = true, failed = false) }
            val result = catalog.refresh()
            val manifest = catalog.manifest()
            lists.value = Lists(generatedAt = manifest?.generatedAt, refreshing = false, failed = result.isFailure)
        }
    }

    private fun readEnv() = Env(environment.privateDnsMode(), environment.vpnNetworkActive())

    private fun warnings(
        settings: FilterSettings?,
        vpn: VpnState,
        details: VpnDetails,
        e: Env,
    ): Set<HomeWarning> =
        buildSet {
            val active = vpn == VpnState.RUNNING || vpn == VpnState.STARTING || vpn == VpnState.PAUSED
            if (vpn == VpnState.REPLACED || (!active && e.otherVpn)) add(HomeWarning.OTHER_VPN)
            if (vpn == VpnState.STOPPED && details.interrupted && HomeWarning.OTHER_VPN !in this) add(HomeWarning.FILTER_STOPPED)
            if (e.privateDns == PrivateDnsMode.SPECIFIC_PROVIDER || details.privateDnsHostname != null) add(HomeWarning.PRIVATE_DNS)
            if (vpn == VpnState.RUNNING && details.listsLoaded == 0) add(HomeWarning.NO_LISTS)
            if (settings != null && settings.shieldMode != ShieldMode.BLUR && environment.sdkInt < COVER_FIRST_MIN_SDK) {
                add(HomeWarning.OLD_ANDROID)
            }
        }
}
