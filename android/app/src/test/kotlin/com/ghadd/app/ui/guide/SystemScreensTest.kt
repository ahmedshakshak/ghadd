package com.ghadd.app.ui.guide

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import com.ghadd.app.shield.AndroidShieldStoppedNotifier
import com.ghadd.feature.shield.GhaddAccessibilityService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class SystemScreensTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val serviceKey = "${context.packageName}/${GhaddAccessibilityService::class.java.name}"

    /** Records what starts, and refuses intents that [refuse] matches, as a phone without that page does. */
    private class RecordingContext(
        base: Context,
        private val refuse: (Intent) -> Boolean,
    ) : ContextWrapper(base) {
        val started = mutableListOf<Intent>()

        override fun startActivity(intent: Intent) {
            if (refuse(intent)) throw ActivityNotFoundException()
            started += intent
        }
    }

    @Test
    fun `accessibility settings ask Settings to highlight Ghadd's row`() {
        val intent = accessibilitySettingsIntent(context)
        assertEquals(Settings.ACTION_ACCESSIBILITY_SETTINGS, intent.action)
        assertEquals(serviceKey, intent.getStringExtra(EXTRA_FRAGMENT_ARG_KEY))
        val args: Bundle? = intent.getBundleExtra(EXTRA_SHOW_FRAGMENT_ARGS)
        assertEquals(serviceKey, args?.getString(EXTRA_FRAGMENT_ARG_KEY))
    }

    @Test
    fun `opening accessibility starts the highlight intent`() {
        val recorder = RecordingContext(context) { false }
        recorder.openSystemScreen(SystemScreen.ACCESSIBILITY)
        val opened = recorder.started.single()
        assertEquals(Settings.ACTION_ACCESSIBILITY_SETTINGS, opened.action)
        assertEquals(serviceKey, opened.getStringExtra(EXTRA_FRAGMENT_ARG_KEY))
        assertTrue(opened.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
    }

    @Test
    fun `a phone that refuses the extras gets the plain page`() {
        val recorder = RecordingContext(context) { it.hasExtra(EXTRA_FRAGMENT_ARG_KEY) }
        recorder.openSystemScreen(SystemScreen.ACCESSIBILITY)
        val opened = recorder.started.single()
        assertEquals(Settings.ACTION_ACCESSIBILITY_SETTINGS, opened.action)
        assertNull(opened.getStringExtra(EXTRA_FRAGMENT_ARG_KEY))
    }

    @Test
    fun `app info opens Ghadd's own page`() {
        val recorder = RecordingContext(context) { false }
        recorder.openSystemScreen(SystemScreen.APP_INFO)
        val opened = recorder.started.single()
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, opened.action)
        assertEquals("package:${context.packageName}", opened.dataString)
    }

    @Test
    fun `a phone that hides the battery list falls back to app info`() {
        val recorder = RecordingContext(context) { it.action == Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS }
        recorder.openSystemScreen(SystemScreen.BATTERY_OPTIMIZATION)
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, recorder.started.single().action)
    }

    @Test
    fun `nothing opens and nothing crashes when every page is missing`() {
        val recorder = RecordingContext(context) { true }
        SystemScreen.entries.forEach { recorder.openSystemScreen(it) }
        assertTrue(recorder.started.isEmpty())
    }

    @Test
    fun `vpn and network open their pages`() {
        val recorder = RecordingContext(context) { false }
        recorder.openSystemScreen(SystemScreen.VPN)
        recorder.openSystemScreen(SystemScreen.NETWORK)
        assertEquals(listOf(Settings.ACTION_VPN_SETTINGS, Settings.ACTION_WIRELESS_SETTINGS), recorder.started.map { it.action })
    }

    @Test
    fun `the shield stopped notice also highlights Ghadd's row`() {
        shadowOf(context as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        AndroidShieldStoppedNotifier(context) { true }.show()
        val notifications = context.getSystemService(NotificationManager::class.java)
        val opened = shadowOf(shadowOf(notifications).allNotifications.single().contentIntent).savedIntent
        assertEquals(Settings.ACTION_ACCESSIBILITY_SETTINGS, opened.action)
        assertEquals(serviceKey, opened.getStringExtra(EXTRA_FRAGMENT_ARG_KEY))
    }
}
