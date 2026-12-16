package com.ghadd.app.shield

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import com.ghadd.app.MainActivity
import com.ghadd.feature.shield.GhaddAccessibilityService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class ShieldV1AndroidTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val notifications = context.getSystemService(NotificationManager::class.java)

    @Test
    fun `wrong-cover counts survive a restart of the app`() {
        SharedPreferencesWrongCoverLog(context).apply {
            record("com.example.bank")
            record("com.example.bank")
        }
        assertEquals(mapOf("com.example.bank" to 2), SharedPreferencesWrongCoverLog(context).counts.value)
        SharedPreferencesWrongCoverLog(context).clear()
        assertTrue(SharedPreferencesWrongCoverLog(context).counts.value.isEmpty())
    }

    @Test
    fun `the stop notice opens accessibility settings and offers keep running`() {
        shadowOf(context as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val notifier = AndroidShieldStoppedNotifier(context) { true }
        notifier.show()
        val posted = shadowOf(notifications).allNotifications.single()
        assertEquals("The screen shield stopped", posted.extras.getString("android.title"))
        assertEquals(Settings.ACTION_ACCESSIBILITY_SETTINGS, shadowOf(posted.contentIntent).savedIntent.action)
        assertEquals("Keep it running", posted.actions.single().title)
        assertEquals(
            AndroidShieldStoppedNotifier.CHANNEL_ID,
            notifications.getNotificationChannel(AndroidShieldStoppedNotifier.CHANNEL_ID).id,
        )
        notifier.cancel()
        assertTrue(shadowOf(notifications).allNotifications.isEmpty())
    }

    @Test
    fun `before the shield disclosure the stop notice opens the app, not accessibility settings`() {
        shadowOf(context as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        AndroidShieldStoppedNotifier(context) { false }.show()
        val posted = shadowOf(notifications).allNotifications.single()
        val opened = shadowOf(posted.contentIntent).savedIntent
        assertEquals(MainActivity::class.java.name, opened.component?.className)
        assertNotEquals(Settings.ACTION_ACCESSIBILITY_SETTINGS, opened.action)
    }

    @Test
    fun `no notice without the notification permission`() {
        shadowOf(context as Application).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        AndroidShieldStoppedNotifier(context) { true }.show()
        assertTrue(shadowOf(notifications).allNotifications.isEmpty())
    }

    @Test
    fun `the shield counts as enabled only when Android lists our service`() {
        assertFalse(AccessibilityServiceSettings.isShieldEnabled(context))
        val component = "${context.packageName}/${GhaddAccessibilityService::class.java.name}"
        Settings.Secure.putString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, component)
        assertTrue(AccessibilityServiceSettings.isShieldEnabled(context))
    }
}
