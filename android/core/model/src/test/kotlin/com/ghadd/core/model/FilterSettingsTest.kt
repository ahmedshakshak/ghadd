package com.ghadd.core.model

import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class FilterSettingsTest {
    @Test
    fun `defaults follow the decision records`() {
        val settings = FilterSettings(genderTarget = GenderTarget.WOMEN)
        assertEquals(ShieldMode.SMART_STRICT, settings.shieldMode)
        assertEquals(30, settings.closeButtonDelay.seconds)
        assertEquals(YouTubeRestriction.MODERATE, settings.youTubeRestriction)
        assertEquals(false, settings.hideAllPeople)
        assertEquals(false, settings.coverProtectedScreens)
        assertEquals(emptySet<String>(), settings.filterBypassApps)
        assertEquals(emptySet<String>(), settings.allowedDomains)
    }

    @Test
    fun `settings stored before coverProtectedScreens existed still load`() {
        val old = """{"genderTarget":"WOMEN","shieldMode":"BLUR","shieldAllowlist":["com.example.bank"]}"""
        val settings = Json.decodeFromString(FilterSettings.serializer(), old)
        assertEquals(false, settings.coverProtectedScreens)
        assertEquals(ShieldMode.BLUR, settings.shieldMode)
        assertEquals(setOf("com.example.bank"), settings.shieldAllowlist)
    }

    @Test
    fun `settings stored before the filter bypass and allowed domains existed still load`() {
        val old =
            """{"genderTarget":"MEN","shieldAllowlist":[],"blockedApps":["app-x"],""" +
                """"listOverrides":{"hagezi-pro":true},"coverProtectedScreens":true}"""
        val settings = Json.decodeFromString(FilterSettings.serializer(), old)
        assertEquals(emptySet<String>(), settings.filterBypassApps)
        assertEquals(emptySet<String>(), settings.allowedDomains)
        assertEquals(setOf("app-x"), settings.blockedApps)
        assertEquals(true, settings.coverProtectedScreens)
    }

    @Test
    fun `settings survive a JSON round trip`() {
        val settings =
            FilterSettings(
                genderTarget = GenderTarget.BOTH,
                shieldAllowlist = setOf("com.example.bank"),
                blockedApps = setOf("app-tiktok"),
                listOverrides = mapOf("hagezi-pro" to true),
                coverProtectedScreens = true,
                filterBypassApps = setOf("com.example.bank"),
                allowedDomains = setOf("example.org"),
            )
        val json = Json.encodeToString(FilterSettings.serializer(), settings)
        assertEquals(settings, Json.decodeFromString(FilterSettings.serializer(), json))
    }

    @Test
    fun `distribution ids match lists yaml`() {
        assertEquals(Distribution.PLAY, Distribution.fromId("play"))
        assertEquals(Distribution.APK, Distribution.fromId("apk"))
        assertThrows<IllegalArgumentException> { Distribution.fromId("web") }
    }
}
