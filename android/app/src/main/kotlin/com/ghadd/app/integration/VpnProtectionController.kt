package com.ghadd.app.integration

import android.content.Context
import com.ghadd.feature.vpn.FilterIntent
import com.ghadd.feature.vpn.RestoreTrigger
import com.ghadd.feature.vpn.VpnController
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlin.time.Duration
import com.ghadd.feature.vpn.VpnState as FeatureVpnState

/** The app's view of one `feature:vpn` state. */
data class ProtectionSnapshot(
    val state: VpnState,
    val details: VpnDetails,
)

/**
 * Maps the feature state onto the UI state. A revoke that no other VPN caused (the user turned the
 * VPN off in Android settings) reads as Stopped. Stopped while the user wants the filter on reads
 * as interrupted (decision 0038).
 */
fun FeatureVpnState.toSnapshot(intent: FilterIntent = FilterIntent()): ProtectionSnapshot =
    when (this) {
        FeatureVpnState.Stopped -> ProtectionSnapshot(VpnState.STOPPED, VpnDetails(interrupted = intent.wanted))
        FeatureVpnState.Starting -> ProtectionSnapshot(VpnState.STARTING, VpnDetails())
        is FeatureVpnState.Running ->
            ProtectionSnapshot(
                VpnState.RUNNING,
                VpnDetails(privateDnsHostname = privateDnsHostname, listsLoaded = listsLoaded, alwaysOn = alwaysOn),
            )
        is FeatureVpnState.Paused -> ProtectionSnapshot(VpnState.PAUSED, VpnDetails(pausedUntilMillis = untilMillis))
        is FeatureVpnState.Revoked ->
            ProtectionSnapshot(if (byOtherVpn) VpnState.REPLACED else VpnState.STOPPED, VpnDetails())
    }

/** Says the user's DNS server keeps failing (decision 0048), only while the filter runs. */
fun ProtectionSnapshot.withDnsServerFailing(failing: Boolean): ProtectionSnapshot =
    if (failing && state == VpnState.RUNNING) copy(details = details.copy(dnsServerFailing = true)) else this

/** Production [ProtectionController]. [VpnController] must be configured in `Application.onCreate`. */
class VpnProtectionController(
    private val context: Context,
    featureState: StateFlow<FeatureVpnState> = VpnController.state,
    intent: Flow<FilterIntent> = VpnController.intentStore(context).state,
    dnsServerFailing: Flow<Boolean> = VpnController.dnsServerFailing,
) : ProtectionController {
    private val snapshots: Flow<ProtectionSnapshot> =
        combine(featureState, intent, dnsServerFailing) { state, i, failing ->
            state.toSnapshot(i).withDnsServerFailing(failing)
        }

    override val vpnState: Flow<VpnState> = snapshots.map { it.state }
    override val vpnDetails: Flow<VpnDetails> = snapshots.map { it.details }

    /** The UI asks for consent first. Without it this does nothing. */
    override fun startVpn() {
        VpnController.start(context)
    }

    override fun stopVpn() = VpnController.stop()

    override fun pauseVpn(duration: Duration?) = VpnController.pause(duration)

    override fun resumeVpn() = VpnController.resume()

    override fun restoreIfWanted() {
        VpnController.restore(context, RestoreTrigger.APP_OPENED)
    }
}
