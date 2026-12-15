package com.ghadd.app.integration

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOf

/** State of the domain-filter VPN. Extra facts for the UI are in [VpnDetails]. */
enum class VpnState {
    STOPPED,
    STARTING,
    RUNNING,

    /** Filtering is off until [VpnDetails.pausedUntilMillis]. The service and its notification stay. */
    PAUSED,

    /** Another VPN app took over, or the user revoked the permission. */
    REPLACED,
}

/** Facts the UI shows next to [VpnState]. Fields not in use for the current state are null. */
data class VpnDetails(
    /** Wall-clock end of a pause, set while [VpnState.PAUSED]. */
    val pausedUntilMillis: Long? = null,
    /** Host of Android's Private DNS, when set. It sends DNS around the tunnel. */
    val privateDnsHostname: String? = null,
    /** Block and observe lists in use while running. 0 means none downloaded yet. */
    val listsLoaded: Int? = null,
)

/**
 * Seam between the app and `feature:vpn`. The system VPN permission is requested by the UI
 * (`VpnService.prepare`) before [startVpn] is called.
 */
interface ProtectionController {
    val vpnState: Flow<VpnState>

    val vpnDetails: Flow<VpnDetails> get() = flowOf(VpnDetails())

    fun startVpn()

    fun stopVpn()

    /** Ends a pause at once. */
    fun resumeVpn() = Unit
}

/**
 * Holds the requested state in memory and starts no tunnel. Used by previews and tests only;
 * production uses [VpnProtectionController].
 */
class InMemoryProtectionController(
    initial: VpnState = VpnState.STOPPED,
) : ProtectionController {
    private val state = MutableStateFlow(initial)
    private val details = MutableStateFlow(VpnDetails())
    override val vpnState: Flow<VpnState> = state.asStateFlow()
    override val vpnDetails: Flow<VpnDetails> = details.asStateFlow()

    override fun startVpn() {
        state.value = VpnState.RUNNING
    }

    override fun stopVpn() {
        state.value = VpnState.STOPPED
    }

    override fun resumeVpn() {
        if (state.value == VpnState.PAUSED) state.value = VpnState.RUNNING
    }

    /** Test hook: simulate a state change from the service. */
    fun emit(
        value: VpnState,
        info: VpnDetails = VpnDetails(),
    ) {
        details.value = info
        state.value = value
    }
}
