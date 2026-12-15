package com.ghadd.app.integration

import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34])
class SystemIntegrationTest {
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
