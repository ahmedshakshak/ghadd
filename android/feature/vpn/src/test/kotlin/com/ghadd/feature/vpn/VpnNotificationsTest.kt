package com.ghadd.feature.vpn

import android.app.Notification
import android.app.PendingIntent
import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VpnNotificationsTest {
    private val context = RuntimeEnvironment.getApplication()
    private val notifications = VpnNotifications(context).also { it.createChannel() }
    private val extra =
        NotificationAction("Pause shield 15 min", PendingIntent.getBroadcast(context, 1, Intent("test"), PendingIntent.FLAG_IMMUTABLE))

    private fun titles(
        state: VpnState,
        extra: NotificationAction? = null,
    ) = notifications
        .build(state, extra)
        .actions
        .orEmpty()
        .map { it.title.toString() }

    @Test
    fun `running shows pause, and the app's button after it`() {
        assertEquals(listOf("Pause 15 min"), titles(VpnState.Running(3)))
        assertEquals(listOf("Pause 15 min", "Pause shield 15 min"), titles(VpnState.Running(3), extra))
    }

    @Test
    fun `the stopped notice is calm, tells the truth and opens the app`() {
        val notification = notifications.buildStopped()
        assertEquals("Filter stopped", notification.extras.getCharSequence("android.title").toString())
        assertEquals(
            "Sites are not filtered right now. Tap to turn the filter back on.",
            notification.extras.getCharSequence("android.text").toString(),
        )
        assertEquals(VpnNotifications.STATUS_CHANNEL_ID, notification.channelId)
        assertTrue("dismissable", notification.flags and Notification.FLAG_ONGOING_EVENT == 0)
        assertTrue(notification.flags and Notification.FLAG_AUTO_CANCEL != 0)
        assertTrue(notification.actions.isNullOrEmpty())
    }

    @Test
    fun `the stopped notice has its own id, apart from the service's`() {
        assertNotEquals(VpnNotifications.NOTIFICATION_ID, VpnNotifications.STOPPED_NOTIFICATION_ID)
    }

    @Test
    fun `paused shows the end time and resume`() {
        val notification = notifications.build(VpnState.Paused(untilMillis = 0L), extra)
        assertEquals("Filter is paused", notification.extras.getCharSequence("android.title").toString())
        assertEquals(listOf("Turn back on", "Pause shield 15 min"), notification.actions.map { it.title.toString() })
    }

    @Test
    fun `a pause with no end says so and offers to turn it back on`() {
        val notification = notifications.build(VpnState.Paused(untilMillis = null), extra)
        assertEquals("Paused until you turn it back on.", notification.extras.getCharSequence("android.text").toString())
        assertEquals(
            "Turn back on",
            notification.actions
                .first()
                .title
                .toString(),
        )
    }
}
