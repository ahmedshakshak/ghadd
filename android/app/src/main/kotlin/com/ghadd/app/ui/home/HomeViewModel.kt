package com.ghadd.app.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ghadd.app.data.ListCatalog
import com.ghadd.app.data.SettingsStore
import com.ghadd.app.integration.COVER_FIRST_MIN_SDK
import com.ghadd.app.integration.PrivateDnsMode
import com.ghadd.app.integration.ProtectionController
import com.ghadd.app.integration.ShieldStatus
import com.ghadd.app.integration.SystemEnvironment
import com.ghadd.app.integration.VpnDetails
import com.ghadd.app.integration.VpnState
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.ShieldMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class HomeWarning { OTHER_VPN, PRIVATE_DNS, OLD_ANDROID, NO_LISTS }

data class HomeUiState(
    val vpnState: VpnState = VpnState.STOPPED,
    val vpnDetails: VpnDetails = VpnDetails(),
    val shieldEnabled: Boolean = false,
    val settings: FilterSettings? = null,
    /** `generatedAt` of the installed lists, or null before the first download. */
    val listsGeneratedAt: String? = null,
    val refreshing: Boolean = false,
    val refreshFailed: Boolean = false,
    val warnings: Set<HomeWarning> = emptySet(),
)

class HomeViewModel(
    settings: SettingsStore,
    private val protection: ProtectionController,
    shield: ShieldStatus,
    private val catalog: ListCatalog,
    private val environment: SystemEnvironment,
) : ViewModel() {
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

    val state: StateFlow<HomeUiState> =
        combine(
            settings.settings,
            combine(protection.vpnState, protection.vpnDetails, ::Pair),
            shield.accessibilityEnabled,
            env,
            lists,
        ) { s, (vpn, details), shieldOn, e, l ->
            HomeUiState(
                vpnState = vpn,
                vpnDetails = details,
                shieldEnabled = shieldOn,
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

    /** Re-reads the phone's state. Call when the screen comes back to the foreground. */
    fun refresh() {
        env.value = readEnv()
        viewModelScope.launch {
            val manifest = catalog.manifest()
            lists.update { it.copy(generatedAt = manifest?.generatedAt) }
        }
    }

    fun stopProtection() = protection.stopVpn()

    fun resumeProtection() = protection.resumeVpn()

    /** Call after the system VPN prompt returned OK. */
    fun startProtection() = protection.startVpn()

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
            if (e.privateDns == PrivateDnsMode.SPECIFIC_PROVIDER || details.privateDnsHostname != null) add(HomeWarning.PRIVATE_DNS)
            if (vpn == VpnState.RUNNING && details.listsLoaded == 0) add(HomeWarning.NO_LISTS)
            if (settings != null && settings.shieldMode != ShieldMode.BLUR && environment.sdkInt < COVER_FIRST_MIN_SDK) {
                add(HomeWarning.OLD_ANDROID)
            }
        }
}
