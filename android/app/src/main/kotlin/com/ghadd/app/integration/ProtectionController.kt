package com.ghadd.app.integration

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlin.time.Duration

/** State of the domain-filter VPN. Extra facts for the UI are in [VpnDetails]. */
enum class VpnState {
    STOPPED,
    STARTING,
    RUNNING,

    /**
     * Filtering is off until [VpnDetails.pausedUntilMillis], or until the user turns it back on
     * when that is null. The service and its notification stay.
     */
    PAUSED,

    /** Another VPN app took over, or the user revoked the permission. */
    REPLACED,
}

/** Facts the UI shows next to [VpnState]. Fields not in use for the current state are null. */
data class VpnDetails(
    /** Wall-clock end of a pause while [VpnState.PAUSED]. Null there means until the user turns it back on. */
    val pausedUntilMillis: Long? = null,
    /** Host of Android's Private DNS, when set. It sends DNS around the tunnel. */
    val privateDnsHostname: String? = null,
    /** Block and observe lists in use while running. 0 means none downloaded yet. */
    val listsLoaded: Int? = null,
    /** While running: Ghadd is Android's always-on VPN. Null when unknown. */
    val alwaysOn: Boolean? = null,
    /** The user wants the filter on, but it is off: Android stopped it (decision 0038). */
    val interrupted: Boolean = false,
    /** While running: the user's own DNS server keeps failing, so Cloudflare and Quad9 answer for now (decision 0048). */
    val dnsServerFailing: Boolean = false,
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

    /**
     * Pauses filtering for [duration], or until [resumeVpn] when null (decision 0045). Not a stop:
     * under always-on lockdown a stop would cut the internet (decision 0031).
     */
    fun pauseVpn(duration: Duration?) = Unit

    /** Ends a pause at once. */
    fun resumeVpn() = Unit

    /** Turns the filter back on if the user wants it on and Android stopped it (decision 0038). */
    fun restoreIfWanted() = Unit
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

    /** The state right now, for tests. */
    val current: VpnState get() = state.value

    /** How often the UI asked to bring a stopped filter back. */
    var restoreRequests = 0
        private set

    override fun startVpn() {
        state.value = VpnState.RUNNING
    }

    override fun stopVpn() {
        state.value = VpnState.STOPPED
    }

    override fun pauseVpn(duration: Duration?) {
        if (state.value != VpnState.RUNNING && state.value != VpnState.PAUSED) return
        details.value = VpnDetails(pausedUntilMillis = duration?.let { PAUSE_START + it.inWholeMilliseconds })
        state.value = VpnState.PAUSED
    }

    override fun resumeVpn() {
        if (state.value == VpnState.PAUSED) {
            details.value = VpnDetails()
            state.value = VpnState.RUNNING
        }
    }

    override fun restoreIfWanted() {
        restoreRequests++
    }

    companion object {
        /** Wall clock the in-memory pauses start at. */
        const val PAUSE_START = 1_000_000L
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
