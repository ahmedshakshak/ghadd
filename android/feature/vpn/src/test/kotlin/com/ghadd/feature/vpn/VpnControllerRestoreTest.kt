package com.ghadd.feature.vpn

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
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
        assertEquals(RestoreAction.START, VpnController.restore(app, RestoreTrigger.PROCESS_START))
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

    @Test
    fun `without consent the stale service goes and a calm notice comes, once`() {
        ShadowVpnService.setPrepareResult(Intent("consent"))
        store.update { FilterIntent(wanted = true) }
        assertEquals(RestoreAction.TELL_STOPPED, VpnController.restore(app, RestoreTrigger.PROCESS_START))
        assertEquals(GhaddVpnService::class.java.name, shadowOf(app).nextStoppedService.component?.className)
        val shown = notifications.getNotification(VpnNotifications.STOPPED_NOTIFICATION_ID)
        assertEquals("Filter stopped", shown.extras.getCharSequence("android.title").toString())
        assertTrue(store.state.value.told)
        assertTrue(store.state.value.wanted)

        app.getSystemService(NotificationManager::class.java).cancelAll()
        assertEquals(RestoreAction.NOTHING, VpnController.restore(app, RestoreTrigger.PROCESS_START))
        assertTrue(notifications.allNotifications.isEmpty())
    }

    @Test
    fun `under always-on Android's notice is enough`() {
        ShadowVpnService.setPrepareResult(Intent("consent"))
        store.update { FilterIntent(wanted = true, alwaysOn = true) }
        assertEquals(RestoreAction.TELL_STOPPED, VpnController.restore(app, RestoreTrigger.PROCESS_START))
        assertTrue(notifications.allNotifications.isEmpty())
    }
}
