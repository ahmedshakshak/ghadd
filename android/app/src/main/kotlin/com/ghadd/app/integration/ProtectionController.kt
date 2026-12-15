package com.ghadd.app.integration

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** State of the domain-filter VPN. */
enum class VpnState {
    STOPPED,
    STARTING,
    RUNNING,

    /** Another VPN app took over, or the user revoked the permission. */
    REPLACED,
}

/**
 * Seam between the app and `feature:vpn`. The system VPN permission is requested by the UI
 * (`VpnService.prepare`) before [startVpn] is called.
 */
interface ProtectionController {
    val vpnState: Flow<VpnState>

    fun startVpn()

    fun stopVpn()
}

/**
 * Holds the requested state in memory and starts no tunnel. Used until `feature:vpn` provides a
 * controller; see `AppContainer.protectionController`.
 */
class InMemoryProtectionController(
    initial: VpnState = VpnState.STOPPED,
) : ProtectionController {
    private val state = MutableStateFlow(initial)
    override val vpnState: Flow<VpnState> = state.asStateFlow()

    override fun startVpn() {
        state.value = VpnState.RUNNING
    }

    override fun stopVpn() {
        state.value = VpnState.STOPPED
    }

    /** Test hook: simulate a state change from the service. */
    fun emit(value: VpnState) {
        state.value = value
    }
}
