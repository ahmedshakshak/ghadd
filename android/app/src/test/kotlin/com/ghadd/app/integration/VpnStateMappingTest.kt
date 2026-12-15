package com.ghadd.app.integration

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import com.ghadd.feature.vpn.VpnState as FeatureVpnState

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34])
class VpnStateMappingTest {
    @Test
    fun `stopped and starting map one to one`() {
        assertEquals(ProtectionSnapshot(VpnState.STOPPED, VpnDetails()), FeatureVpnState.Stopped.toSnapshot())
        assertEquals(ProtectionSnapshot(VpnState.STARTING, VpnDetails()), FeatureVpnState.Starting.toSnapshot())
    }

    @Test
    fun `running carries the list count and the private dns host`() {
        val snapshot = FeatureVpnState.Running(listsLoaded = 0, privateDnsHostname = "dns.example").toSnapshot()
        assertEquals(VpnState.RUNNING, snapshot.state)
        assertEquals(0, snapshot.details.listsLoaded)
        assertEquals("dns.example", snapshot.details.privateDnsHostname)
    }

    @Test
    fun `running without private dns has no host`() {
        val snapshot = FeatureVpnState.Running(listsLoaded = 7).toSnapshot()
        assertNull(snapshot.details.privateDnsHostname)
        assertEquals(7, snapshot.details.listsLoaded)
    }

    @Test
    fun `paused carries the end time`() {
        val snapshot = FeatureVpnState.Paused(untilMillis = 1_700_000_000_000).toSnapshot()
        assertEquals(VpnState.PAUSED, snapshot.state)
        assertEquals(1_700_000_000_000, snapshot.details.pausedUntilMillis)
    }

    @Test
    fun `revoked by another vpn is replaced`() {
        assertEquals(VpnState.REPLACED, FeatureVpnState.Revoked(byOtherVpn = true).toSnapshot().state)
    }

    @Test
    fun `revoked by the user reads as stopped`() {
        assertEquals(VpnState.STOPPED, FeatureVpnState.Revoked(byOtherVpn = false).toSnapshot().state)
    }

    @Test
    fun `controller flows follow the feature state`() =
        runTest {
            val feature = MutableStateFlow<FeatureVpnState>(FeatureVpnState.Stopped)
            val controller =
                VpnProtectionController(
                    androidx.test.core.app.ApplicationProvider
                        .getApplicationContext(),
                    feature,
                )
            feature.value = FeatureVpnState.Paused(5)
            assertEquals(VpnState.PAUSED, controller.vpnState.first())
            assertEquals(5L, controller.vpnDetails.first().pausedUntilMillis)
        }
}
