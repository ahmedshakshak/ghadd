package com.ghadd.app.ui.guide

import com.ghadd.app.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Decision 0052: the steps follow the phone maker, the Android version and the build flavor. */
class SettingsGuidesTest {
    private fun samsung(
        sdk: Int = 34,
        distribution: String = "play",
    ) = PhoneInfo("samsung", "samsung", sdk, distribution)

    private fun pixel(
        sdk: Int = 34,
        distribution: String = "play",
    ) = PhoneInfo("Google", "google", sdk, distribution)

    @Test
    fun `accessibility on samsung goes through installed apps`() {
        val guide = settingsGuide(GuideTopic.ACCESSIBILITY, samsung())
        assertEquals(
            listOf(
                R.string.guide_acc_samsung_installed_apps,
                R.string.onb_shield_step_1,
                R.string.onb_shield_step_2,
                R.string.onb_shield_step_3,
            ),
            guide.steps,
        )
        assertEquals(SystemScreen.ACCESSIBILITY, guide.opens)
        assertEquals(R.string.guide_title_shield, guide.title)
    }

    @Test
    fun `accessibility on samsung with android 11 says installed services`() {
        val guide = settingsGuide(GuideTopic.ACCESSIBILITY, samsung(sdk = 30))
        assertEquals(R.string.guide_acc_samsung_installed_services, guide.steps.first())
    }

    @Test
    fun `accessibility on pixel and other phones uses the aosp names`() {
        val steps = listOf(R.string.guide_acc_downloaded_apps, R.string.guide_acc_use_ghadd, R.string.onb_shield_step_3)
        assertEquals(steps, settingsGuide(GuideTopic.ACCESSIBILITY, pixel()).steps)
        assertEquals(steps, settingsGuide(GuideTopic.ACCESSIBILITY, PhoneInfo("Xiaomi", "Redmi", 33, "play")).steps)
        assertEquals(
            listOf(R.string.guide_acc_downloaded_services, R.string.onb_shield_step_2, R.string.onb_shield_step_3),
            settingsGuide(GuideTopic.ACCESSIBILITY, pixel(sdk = 30)).steps,
        )
    }

    @Test
    fun `a samsung brand on another manufacturer name still counts as samsung`() {
        assertTrue(PhoneInfo("Samsung Electronics", sdk = 34, distribution = "play").samsung)
        assertFalse(PhoneInfo("Google", "google", 34, "play").samsung)
    }

    @Test
    fun `restricted setting help only for the apk build on android 13 and later`() {
        assertTrue(settingsGuide(GuideTopic.ACCESSIBILITY, pixel(sdk = 33, distribution = "apk")).restrictedHelp)
        assertTrue(settingsGuide(GuideTopic.ACCESSIBILITY, samsung(sdk = 36, distribution = "apk")).restrictedHelp)
        assertFalse(settingsGuide(GuideTopic.ACCESSIBILITY, pixel(sdk = 32, distribution = "apk")).restrictedHelp)
        assertFalse(settingsGuide(GuideTopic.ACCESSIBILITY, pixel(sdk = 36, distribution = "play")).restrictedHelp)
        assertFalse(settingsGuide(GuideTopic.BATTERY, pixel(sdk = 36, distribution = "apk")).restrictedHelp)
    }

    @Test
    fun `battery on samsung with android 12 and later opens app info and picks unrestricted`() {
        val guide = settingsGuide(GuideTopic.BATTERY, samsung(sdk = 31))
        assertEquals(SystemScreen.APP_INFO, guide.opens)
        assertEquals(listOf(R.string.guide_battery_samsung_tap_battery, R.string.guide_battery_samsung_unrestricted), guide.steps)
    }

    @Test
    fun `battery on samsung with android 11 uses the optimization list`() {
        val guide = settingsGuide(GuideTopic.BATTERY, samsung(sdk = 30))
        assertEquals(SystemScreen.BATTERY_OPTIMIZATION, guide.opens)
        assertEquals(listOf(R.string.guide_battery_samsung_list_all, R.string.guide_battery_samsung_switch_off), guide.steps)
    }

    @Test
    fun `battery on pixel uses the optimization list`() {
        val guide = settingsGuide(GuideTopic.BATTERY, pixel())
        assertEquals(SystemScreen.BATTERY_OPTIMIZATION, guide.opens)
        assertEquals(
            listOf(R.string.guide_battery_list_all, R.string.onb_shield_step_1, R.string.guide_battery_dont_optimize),
            guide.steps,
        )
    }

    @Test
    fun `always-on vpn has the same steps on every phone`() {
        val steps = listOf(R.string.guide_vpn_gear, R.string.guide_vpn_always_on)
        assertEquals(steps, settingsGuide(GuideTopic.ALWAYS_ON_VPN, samsung()).steps)
        assertEquals(steps, settingsGuide(GuideTopic.ALWAYS_ON_VPN, pixel(sdk = 30)).steps)
        assertEquals(SystemScreen.VPN, settingsGuide(GuideTopic.ALWAYS_ON_VPN, pixel()).opens)
    }

    @Test
    fun `private dns on samsung starts in more connection settings`() {
        val tail = listOf(R.string.guide_dns_private, R.string.guide_dns_automatic, R.string.guide_dns_save)
        assertEquals(listOf(R.string.guide_dns_samsung_more) + tail, settingsGuide(GuideTopic.PRIVATE_DNS, samsung()).steps)
        assertEquals(tail, settingsGuide(GuideTopic.PRIVATE_DNS, pixel()).steps)
        assertEquals(SystemScreen.NETWORK, settingsGuide(GuideTopic.PRIVATE_DNS, pixel()).opens)
    }
}
