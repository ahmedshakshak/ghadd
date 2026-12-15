package com.ghadd.app.integration

import android.content.ComponentName
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34])
class SystemIntegrationTest {
    private val shield = SettingsShieldStatus.SHIELD_SERVICE

    @Test
    fun `component name matches the documented service`() {
        assertEquals("com.ghadd.feature.shield/.GhaddAccessibilityService", shield.flattenToShortString())
    }

    @Test
    fun `detects the service in short and full form among others`() {
        val other = "com.other/com.other.Service"
        assertTrue(SettingsShieldStatus.isServiceEnabled("$other:com.ghadd.feature.shield/.GhaddAccessibilityService", shield))
        assertTrue(
            SettingsShieldStatus.isServiceEnabled(
                "com.ghadd.feature.shield/com.ghadd.feature.shield.GhaddAccessibilityService:$other",
                shield,
            ),
        )
    }

    @Test
    fun `does not match other services, null or garbage`() {
        assertFalse(SettingsShieldStatus.isServiceEnabled(null, shield))
        assertFalse(SettingsShieldStatus.isServiceEnabled("", shield))
        assertFalse(SettingsShieldStatus.isServiceEnabled("garbage::", shield))
        assertFalse(SettingsShieldStatus.isServiceEnabled("com.ghadd.feature.shield/.Other", shield))
        assertFalse(SettingsShieldStatus.isServiceEnabled("com.other/.GhaddAccessibilityService", shield))
    }

    @Test
    fun `status flow reads the secure setting`() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<android.content.Context>()
            val status = SettingsShieldStatus(context)
            assertFalse(status.accessibilityEnabled.first())
            Settings.Secure.putString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                ComponentName("com.ghadd.feature.shield", "com.ghadd.feature.shield.GhaddAccessibilityService").flattenToString(),
            )
            assertTrue(status.accessibilityEnabled.first())
        }

    @Test
    fun `parses private dns modes`() {
        assertEquals(PrivateDnsMode.OFF, AndroidSystemEnvironment.parsePrivateDnsMode("off"))
        assertEquals(PrivateDnsMode.AUTOMATIC, AndroidSystemEnvironment.parsePrivateDnsMode("opportunistic"))
        assertEquals(PrivateDnsMode.SPECIFIC_PROVIDER, AndroidSystemEnvironment.parsePrivateDnsMode("hostname"))
        assertEquals(PrivateDnsMode.UNKNOWN, AndroidSystemEnvironment.parsePrivateDnsMode(null))
    }

    @Test
    fun `private dns setting is read from global settings`() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        Settings.Global.putString(context.contentResolver, "private_dns_mode", "hostname")
        assertEquals(PrivateDnsMode.SPECIFIC_PROVIDER, AndroidSystemEnvironment(context).privateDnsMode())
    }
}
