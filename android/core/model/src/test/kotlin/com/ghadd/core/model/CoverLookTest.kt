package com.ghadd.core.model

import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Decision 0061: how covers look, their defaults per mode, old saved values and the blur strength. */
class CoverLookTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `blur after it shows blurs by default, the cover-first modes are solid`() {
        val blur = FilterSettings(GenderTarget.WOMEN, shieldMode = ShieldMode.BLUR)
        assertNull(blur.coverLook)
        assertEquals(CoverLook.BLURRED, blur.coverLookEffective)
        assertEquals(CoverLook.SOLID, FilterSettings(GenderTarget.WOMEN, shieldMode = ShieldMode.SMART_STRICT).coverLookEffective)
        assertEquals(CoverLook.SOLID, FilterSettings(GenderTarget.WOMEN, shieldMode = ShieldMode.STRICT_EVERYWHERE).coverLookEffective)
        assertEquals(BlurStrength.DEFAULT, blur.blurStrength)
    }

    @Test
    fun `a chosen look stays when the mode changes`() {
        val solid = FilterSettings(GenderTarget.WOMEN, shieldMode = ShieldMode.BLUR, coverLook = CoverLook.SOLID)
        assertEquals(CoverLook.SOLID, solid.coverLookEffective)
        val blurred = FilterSettings(GenderTarget.WOMEN, shieldMode = ShieldMode.SMART_STRICT, coverLook = CoverLook.BLURRED)
        assertEquals(CoverLook.BLURRED, blurred.copy(shieldMode = ShieldMode.STRICT_EVERYWHERE).coverLookEffective)
    }

    @Test
    fun `settings saved before the cover look existed follow the mode`() {
        val settings = json.decodeFromString(FilterSettings.serializer(), """{"genderTarget":"WOMEN","shieldMode":"BLUR"}""")
        assertNull(settings.coverLook)
        assertEquals(CoverLook.BLURRED, settings.coverLookEffective)
        assertEquals(BlurStrength.DEFAULT, settings.blurStrength)
    }

    @Test
    fun `old standard follows the mode, old frosted is blurred, the strength stays`() {
        val standard =
            json.decodeFromString(
                FilterSettings.serializer(),
                """{"genderTarget":"WOMEN","shieldMode":"SMART_STRICT","coverLook":"STANDARD","frostStrength":70}""",
            )
        assertNull(standard.coverLook)
        assertEquals(CoverLook.SOLID, standard.coverLookEffective)
        assertEquals(CoverLook.BLURRED, standard.copy(shieldMode = ShieldMode.BLUR).coverLookEffective)
        assertEquals(70, standard.blurStrength)
        val frosted =
            json.decodeFromString(
                FilterSettings.serializer(),
                """{"genderTarget":"WOMEN","shieldMode":"SMART_STRICT","coverLook":"FROSTED","frostStrength":30}""",
            )
        assertEquals(CoverLook.BLURRED, frosted.coverLook)
        assertEquals(30, frosted.blurStrength)
        assertNull(CoverLook.fromSaved("SOMETHING_NEW"))
    }

    @Test
    fun `the look and the strength survive a round trip`() {
        for (look in listOf(null, CoverLook.SOLID, CoverLook.BLURRED)) {
            val settings = FilterSettings(GenderTarget.MEN, coverLook = look, blurStrength = 30)
            val text = json.encodeToString(FilterSettings.serializer(), settings)
            assertTrue(text.contains("\"frostStrength\":30"), text)
            assertEquals(settings, json.decodeFromString(FilterSettings.serializer(), text))
        }
    }

    @Test
    fun `resetting the shield brings back the mode's look and the default strength`() {
        val blurred = FilterSettings(GenderTarget.WOMEN, coverLook = CoverLook.BLURRED, blurStrength = 100)
        val reset = blurred.resetShield(clearLists = false)
        assertNull(reset.coverLook)
        assertEquals(BlurStrength.DEFAULT, reset.blurStrength)
        // The site filter reset leaves the look alone.
        assertEquals(CoverLook.BLURRED, blurred.resetSiteFilter(clearLists = true).coverLook)
    }

    @Test
    fun `the strength maps to the cell size from the minimum to the maximum`() {
        assertEquals(BlurStrength.MIN_CELL_DP, BlurStrength.cellDp(BlurStrength.MIN))
        assertEquals(BlurStrength.MAX_CELL_DP, BlurStrength.cellDp(BlurStrength.MAX))
        assertEquals(64f, BlurStrength.cellDp(BlurStrength.DEFAULT))
        assertTrue(BlurStrength.cellDp(40) < BlurStrength.cellDp(60))
    }

    @Test
    fun `a strength outside the slider is pulled in, never below the readable limit`() {
        assertEquals(32f, BlurStrength.cellDp(-50))
        assertEquals(96f, BlurStrength.cellDp(1000))
    }
}
