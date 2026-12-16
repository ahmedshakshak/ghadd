package com.ghadd.feature.vpn

import android.Manifest
import android.app.AppOpsManager
import android.app.NotificationManager
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.NetworkInfo
import android.os.Process
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.shadows.ShadowNetworkCapabilities
import org.robolectric.shadows.ShadowNetworkInfo
import org.robolectric.shadows.ShadowVpnService

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VpnControllerRestoreTest {
    private val app = RuntimeEnvironment.getApplication()
    private val store = InMemoryFilterIntentStore()
    private val notifications get() = shadowOf(app.getSystemService(NotificationManager::class.java))

    @Before
    fun setUp() {
        VpnController.useIntentStore(store)
        VpnController.setState(VpnState.Stopped)
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        // Robolectric's default is "consent needed"; null means the user already agreed.
        ShadowVpnService.setPrepareResult(null)
    }

    @After
    fun tearDown() {
        VpnController.useIntentStore(null)
        VpnController.setState(VpnState.Stopped)
        ShadowVpnService.setPrepareResult(null)
    }

    @Test
    fun `a wanted filter comes back with a restore start`() {
        store.update { FilterIntent(wanted = true) }
        assertEquals(RestoreAction.START, VpnController.restore(app, RestoreTrigger.BACKGROUND))
        assertEquals(GhaddVpnService.ACTION_RESTORE, shadowOf(app).nextStartedService.action)
        assertEquals(VpnState.Starting, VpnController.state.value)
        assertTrue(notifications.allNotifications.isEmpty())
    }

    @Test
    fun `a stopped filter stays stopped`() {
        assertEquals(RestoreAction.NOTHING, VpnController.restore(app, RestoreTrigger.BOOT))
        assertNull(shadowOf(app).nextStartedService)
        assertEquals(VpnState.Stopped, VpnController.state.value)
    }

    private fun withdrawConsent() =
        shadowOf(app.getSystemService(AppOpsManager::class.java))
            .setMode("android:activate_vpn", Process.myUid(), app.packageName, AppOpsManager.MODE_IGNORED)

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

    @Test
    fun `outside boot the restore never calls prepare`() {
        // Review 2026-12-16: prepare takes the VPN from another app. Prepare says "no consent"
        // here; the app op says consent is held, so a start shows prepare was not asked.
        ShadowVpnService.setPrepareResult(Intent("consent"))
        store.update { FilterIntent(wanted = true) }
        assertEquals(RestoreAction.START, VpnController.restore(app, RestoreTrigger.BACKGROUND))
        VpnController.setState(VpnState.Stopped)
        assertEquals(RestoreAction.START, VpnController.restore(app, RestoreTrigger.APP_OPENED))
    }

    @Test
    fun `at boot the restore prepares Ghadd again, since Android forgot it`() {
        ShadowVpnService.setPrepareResult(Intent("consent"))
        store.update { FilterIntent(wanted = true) }
        assertEquals(RestoreAction.TELL_STOPPED, VpnController.restore(app, RestoreTrigger.BOOT))
    }

    @Test
    fun `another VPN is left alone, the intent goes and the user is told`() {
        otherVpnIsUp()
        store.update { FilterIntent(wanted = true) }
        assertEquals(RestoreAction.OTHER_VPN, VpnController.restore(app, RestoreTrigger.BOOT))
        assertNull(shadowOf(app).nextStartedService)
        assertFalse(store.state.value.wanted)
        assertEquals(VpnState.Revoked(byOtherVpn = true), VpnController.state.value)
        val shown = notifications.getNotification(VpnNotifications.STOPPED_NOTIFICATION_ID)
        assertEquals("Another VPN is on", shown.extras.getCharSequence("android.title").toString())
    }

    @Test
    fun `with the app open another VPN shows on Home only`() {
        otherVpnIsUp()
        store.update { FilterIntent(wanted = true) }
        assertEquals(RestoreAction.OTHER_VPN, VpnController.restore(app, RestoreTrigger.APP_OPENED))
        assertEquals(VpnState.Revoked(byOtherVpn = true), VpnController.state.value)
        assertTrue(notifications.allNotifications.isEmpty())
    }

    @Test
    fun `without consent the stale service goes and a calm notice comes, once`() {
        withdrawConsent()
        store.update { FilterIntent(wanted = true) }
        assertEquals(RestoreAction.TELL_STOPPED, VpnController.restore(app, RestoreTrigger.BACKGROUND))
        assertEquals(GhaddVpnService::class.java.name, shadowOf(app).nextStoppedService.component?.className)
        val shown = notifications.getNotification(VpnNotifications.STOPPED_NOTIFICATION_ID)
        assertEquals("Filter stopped", shown.extras.getCharSequence("android.title").toString())
        assertTrue(store.state.value.told)
        assertTrue(store.state.value.wanted)

        app.getSystemService(NotificationManager::class.java).cancelAll()
        assertEquals(RestoreAction.NOTHING, VpnController.restore(app, RestoreTrigger.BACKGROUND))
        assertTrue(notifications.allNotifications.isEmpty())
    }

    @Test
    fun `under always-on Android's notice is enough`() {
        withdrawConsent()
        store.update { FilterIntent(wanted = true, alwaysOn = true) }
        assertEquals(RestoreAction.TELL_STOPPED, VpnController.restore(app, RestoreTrigger.BACKGROUND))
        assertTrue(notifications.allNotifications.isEmpty())
    }
}
