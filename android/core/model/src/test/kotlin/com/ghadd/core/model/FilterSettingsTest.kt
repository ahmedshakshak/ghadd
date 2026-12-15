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
    }

    @Test
    fun `settings survive a JSON round trip`() {
        val settings =
            FilterSettings(
                genderTarget = GenderTarget.BOTH,
                shieldAllowlist = setOf("com.example.bank"),
                blockedApps = setOf("app-tiktok"),
                listOverrides = mapOf("hagezi-pro" to true),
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
