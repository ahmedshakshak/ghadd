package com.ghadd.feature.vpn

import android.Manifest
import android.app.AppOpsManager
import android.app.NotificationManager
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.NetworkInfo
import android.os.Looper
import android.os.Process
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.shadows.ShadowNetworkCapabilities
import org.robolectric.shadows.ShadowNetworkInfo
import org.robolectric.shadows.ShadowVpnService

/**
 * Review 2026-12-16, finding 1: for an app the user once consented to, `VpnService.prepare` takes
 * the VPN from whichever app holds it. The service must never call it. These tests make prepare
 * answer "no consent", so any call to it would show in the result.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GhaddVpnServiceTest {
    private val app = RuntimeEnvironment.getApplication()
    private val store = InMemoryFilterIntentStore(FilterIntent(wanted = true))
    private val notifications get() = shadowOf(app.getSystemService(NotificationManager::class.java))

    @Before
    fun setUp() {
        VpnController.useIntentStore(store)
        VpnController.setState(VpnState.Stopped)
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        ShadowVpnService.setPrepareResult(Intent("consent"))
    }

    @After
    fun tearDown() {
        VpnController.useIntentStore(null)
        VpnController.setState(VpnState.Stopped)
        VpnController.service = null
        ShadowVpnService.setPrepareResult(null)
    }

    private fun service() = Robolectric.buildService(GhaddVpnService::class.java).create().get()

    private fun otherVpnIsUp() {
        val cm = app.getSystemService(ConnectivityManager::class.java)
        val network = ShadowNetwork.newInstance(77)
        val info =
            ShadowNetworkInfo.newInstance(
                NetworkInfo.DetailedState.CONNECTED,
                ConnectivityManager.TYPE_VPN,
                0,
                true,
                NetworkInfo.State.CONNECTED,
            )
        shadowOf(cm).addNetwork(network, info)
        val caps = ShadowNetworkCapabilities.newInstance()
        shadowOf(caps).addTransportType(NetworkCapabilities.TRANSPORT_VPN)
        shadowOf(cm).setNetworkCapabilities(network, caps)
    }

    private fun title(id: Int) =
        notifications
            .getNotification(id)
            ?.extras
            ?.getCharSequence("android.title")
            ?.toString()

    @Test
    fun `a revoke runs on the main thread and does not ask prepare who took over`() {
        val service = service()
        // Android may call onRevoke on a binder thread. Its work waits for the main thread.
        service.onRevoke()
        assertEquals(VpnState.Stopped, VpnController.state.value)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(VpnState.Revoked(byOtherVpn = false), VpnController.state.value)
        assertFalse(store.state.value.wanted)
    }

    @Test
    fun `a revoke while another VPN is up reads as replaced`() {
        otherVpnIsUp()
        service().onRevoke()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(VpnState.Revoked(byOtherVpn = true), VpnController.state.value)
    }

    @Test
    fun `a restore start leaves another VPN alone and says so`() {
        otherVpnIsUp()
        val controller = Robolectric.buildService(GhaddVpnService::class.java, GhaddVpnService.intent(app, GhaddVpnService.ACTION_RESTORE))
        controller.create().startCommand(0, 1)
        assertEquals(VpnState.Revoked(byOtherVpn = true), VpnController.state.value)
        assertFalse(store.state.value.wanted)
        assertEquals("Another VPN is on", title(VpnNotifications.STOPPED_NOTIFICATION_ID))
    }

    @Test
    fun `a pause that cannot end because another VPN is up says so`() {
        otherVpnIsUp()
        service().onPauseChanged(ok = false)
        assertEquals(VpnState.Revoked(byOtherVpn = true), VpnController.state.value)
        assertFalse(store.state.value.wanted)
        assertEquals("Another VPN is on", title(VpnNotifications.STOPPED_NOTIFICATION_ID))
    }

    @Test
    fun `a pause that cannot end for another reason tells the filter stopped`() {
        service().onPauseChanged(ok = false)
        assertEquals(VpnState.Stopped, VpnController.state.value)
        assertEquals(true, store.state.value.wanted)
        assertNull(store.state.value.pausedUntil)
        assertEquals("Filter stopped", title(VpnNotifications.STOPPED_NOTIFICATION_ID))
    }

    @Test
    fun `consent is read from the app op, without prepare`() {
        assertEquals(true, VpnEnvironment.consentHeld(app))
        shadowOf(app.getSystemService(AppOpsManager::class.java))
            .setMode("android:activate_vpn", Process.myUid(), app.packageName, AppOpsManager.MODE_IGNORED)
        assertEquals(false, VpnEnvironment.consentHeld(app))
    }
}
