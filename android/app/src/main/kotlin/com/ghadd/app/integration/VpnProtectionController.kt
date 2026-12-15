package com.ghadd.app.integration

import android.content.Context
import com.ghadd.feature.vpn.VpnController
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import com.ghadd.feature.vpn.VpnState as FeatureVpnState

/** The app's view of one `feature:vpn` state. */
data class ProtectionSnapshot(
    val state: VpnState,
    val details: VpnDetails,
)

/**
 * Maps the feature state onto the UI state. A revoke that no other VPN caused (the user turned the
 * VPN off in Android settings) reads as Stopped.
 */
fun FeatureVpnState.toSnapshot(): ProtectionSnapshot =
    when (this) {
        FeatureVpnState.Stopped -> ProtectionSnapshot(VpnState.STOPPED, VpnDetails())
        FeatureVpnState.Starting -> ProtectionSnapshot(VpnState.STARTING, VpnDetails())
        is FeatureVpnState.Running ->
            ProtectionSnapshot(VpnState.RUNNING, VpnDetails(privateDnsHostname = privateDnsHostname, listsLoaded = listsLoaded))
        is FeatureVpnState.Paused -> ProtectionSnapshot(VpnState.PAUSED, VpnDetails(pausedUntilMillis = untilMillis))
        is FeatureVpnState.Revoked ->
            ProtectionSnapshot(if (byOtherVpn) VpnState.REPLACED else VpnState.STOPPED, VpnDetails())
    }

/** Production [ProtectionController]. [VpnController] must be configured in `Application.onCreate`. */
class VpnProtectionController(
    private val context: Context,
    featureState: StateFlow<FeatureVpnState> = VpnController.state,
) : ProtectionController {
    private val snapshots: Flow<ProtectionSnapshot> = featureState.map { it.toSnapshot() }

    override val vpnState: Flow<VpnState> = snapshots.map { it.state }
    override val vpnDetails: Flow<VpnDetails> = snapshots.map { it.details }

    /** The UI asks for consent first. Without it this does nothing. */
    override fun startVpn() {
        VpnController.start(context)
    }

    override fun stopVpn() = VpnController.stop()

    override fun resumeVpn() = VpnController.resume()
}
