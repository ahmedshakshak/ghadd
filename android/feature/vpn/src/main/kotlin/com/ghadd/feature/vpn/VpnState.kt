package com.ghadd.feature.vpn

/** State of the domain filter, from [VpnController.state]. */
sealed interface VpnState {
    data object Stopped : VpnState

    /** The tunnel is being set up or the lists are loading. DNS may already be filtered. */
    data object Starting : VpnState

    /**
     * Filtering. [listsLoaded] counts the active block and observe lists; 0 before the first
     * download, when only safe search and the built-in protections apply (decision 0023).
     * [privateDnsHostname] is set when Android's Private DNS uses a fixed host: Android then sends
     * DNS there instead of to us, so the UI must ask the user to set Private DNS to Automatic or Off.
     * [alwaysOn] is true when Ghadd is Android's always-on VPN, the strongest guard against kills
     * (decision 0038).
     */
    data class Running(
        val listsLoaded: Int,
        val privateDnsHostname: String? = null,
        val alwaysOn: Boolean = false,
    ) : VpnState

    /**
     * Filtering is off until [untilMillis] (wall clock), or until the user turns it back on when it
     * is null (decision 0045). The tunnel is closed, so DNS goes to the phone's network directly.
     * Under always-on lockdown it goes through us, unfiltered.
     */
    data class Paused(
        val untilMillis: Long?,
    ) : VpnState

    /**
     * Android stopped our VPN. [byOtherVpn] is true when another app now holds the VPN consent,
     * which usually means another VPN started (decision 0004 risk). Best effort.
     */
    data class Revoked(
        val byOtherVpn: Boolean,
    ) : VpnState
}
