package com.ghadd.core.model

import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Decision 0061: how covers look, the frosted strength and when Frosted can show. */
class CoverLookTest {
    @Test
    fun `a fresh install keeps the standard look in every mode`() {
        for (mode in ShieldMode.entries) {
            val settings = FilterSettings(GenderTarget.WOMEN, shieldMode = mode)
            assertEquals(CoverLook.STANDARD, settings.coverLook)
            assertEquals(FrostStrength.DEFAULT, settings.frostStrength)
        }
    }

    @Test
    fun `settings saved before the cover look existed load with the standard look`() {
        val old = """{"genderTarget":"WOMEN","shieldMode":"BLUR","pauseButton":false}"""
        val settings = Json.decodeFromString(FilterSettings.serializer(), old)
        assertEquals(CoverLook.STANDARD, settings.coverLook)
        assertEquals(FrostStrength.DEFAULT, settings.frostStrength)
    }

    @Test
    fun `the look and the strength survive a round trip`() {
        val settings = FilterSettings(GenderTarget.MEN, coverLook = CoverLook.FROSTED, frostStrength = 30)
        val text = Json.encodeToString(FilterSettings.serializer(), settings)
        assertEquals(settings, Json.decodeFromString(FilterSettings.serializer(), text))
    }

    @Test
    fun `resetting the shield brings back the standard look and the default strength`() {
        val frosted = FilterSettings(GenderTarget.WOMEN, coverLook = CoverLook.FROSTED, frostStrength = 100)
        val reset = frosted.resetShield(clearLists = false)
        assertEquals(CoverLook.STANDARD, reset.coverLook)
        assertEquals(FrostStrength.DEFAULT, reset.frostStrength)
        // The site filter reset leaves the look alone.
        assertEquals(CoverLook.FROSTED, frosted.resetSiteFilter(clearLists = true).coverLook)
    }

    @Test
    fun `the strength maps to the radius from the minimum to the maximum`() {
        assertEquals(FrostStrength.MIN_RADIUS_DP, FrostStrength.radiusDp(FrostStrength.MIN))
        assertEquals(FrostStrength.MAX_RADIUS_DP, FrostStrength.radiusDp(FrostStrength.MAX))
        assertEquals(48f, FrostStrength.radiusDp(FrostStrength.DEFAULT))
        assertTrue(FrostStrength.radiusDp(40) < FrostStrength.radiusDp(60))
    }

    @Test
    fun `a strength outside the slider is pulled in, never below the readable limit`() {
        assertEquals(FrostStrength.MIN_RADIUS_DP, FrostStrength.radiusDp(-50))
        assertEquals(FrostStrength.MAX_RADIUS_DP, FrostStrength.radiusDp(1000))
        assertEquals(32f, FilterSettings(GenderTarget.WOMEN, frostStrength = -1).frostRadiusDp)
    }

    @Test
    fun `the radius in pixels follows the screen density`() {
        assertEquals(126, FrostStrength.radiusPx(FrostStrength.DEFAULT, 2.625f))
        assertEquals(84, FrostStrength.radiusPx(FrostStrength.MIN, 2.625f))
        assertEquals(1, FrostStrength.radiusPx(FrostStrength.MIN, 0f))
    }

    @Test
    fun `frosted covers need Android 12 and blur on`() {
        assertEquals(FrostAvailability.OLD_ANDROID, FrostAvailability.of(30, blurEnabled = true, powerSave = false))
        assertEquals(FrostAvailability.AVAILABLE, FrostAvailability.of(31, blurEnabled = true, powerSave = false))
        assertEquals(FrostAvailability.AVAILABLE, FrostAvailability.of(36, blurEnabled = true, powerSave = true))
        assertEquals(FrostAvailability.BATTERY_SAVER, FrostAvailability.of(34, blurEnabled = false, powerSave = true))
        assertEquals(FrostAvailability.OFF_ON_PHONE, FrostAvailability.of(34, blurEnabled = false, powerSave = false))
        assertTrue(FrostAvailability.AVAILABLE.available)
        assertFalse(FrostAvailability.BATTERY_SAVER.available)
    }
}
