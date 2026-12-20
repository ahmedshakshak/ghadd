package com.ghadd.core.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

/** Decision 0059: "Hide people while scrolling" off still checks people in the special cases. */
class HidePeopleWhileScrollingTest {
    private fun off(
        mode: ShieldMode = ShieldMode.SMART_STRICT,
        ads: Boolean = true,
        sponsored: Boolean = true,
        reels: Boolean = true,
    ) = FilterSettings(
        GenderTarget.WOMEN,
        shieldMode = mode,
        hidePeople = false,
        coverAds = ads,
        coverFirstSponsored = sponsored,
        coverFirstShortVideoStart = reels,
    )

    @Test
    fun `cover risky moments first has a special case while any of its three rows is on`() {
        assertTrue(off().hasSpecialCases(coverFirstSupported = true))
        assertTrue(off(ads = false, sponsored = false).hasSpecialCases(true))
        assertTrue(off(ads = false, reels = false).hasSpecialCases(true))
        assertTrue(off(sponsored = false, reels = false).hasSpecialCases(true))
        assertFalse(off(ads = false, sponsored = false, reels = false).hasSpecialCases(true))
        assertTrue(off(ads = false, sponsored = false, reels = false).doesNothing(true))
    }

    @Test
    fun `cover every change first has only the full-screen ad`() {
        assertTrue(off(ShieldMode.STRICT_EVERYWHERE).hasSpecialCases(true))
        assertFalse(off(ShieldMode.STRICT_EVERYWHERE, ads = false).hasSpecialCases(true))
        assertTrue(off(ShieldMode.STRICT_EVERYWHERE, ads = false).doesNothing(true))
    }

    @Test
    fun `blur after it shows covers nothing first, so it has no special case`() {
        assertFalse(off(ShieldMode.BLUR).hasSpecialCases(true))
        assertTrue(off(ShieldMode.BLUR).doesNothing(true))
    }

    @ParameterizedTest
    @EnumSource(ShieldMode::class)
    fun `android 11 to 13 and a build without ad covering have no special case`(mode: ShieldMode) {
        assertFalse(off(mode).hasSpecialCases(coverFirstSupported = false))
        assertFalse(off(mode).hasSpecialCases(coverFirstSupported = true, adCoverAllowed = false))
    }

    @ParameterizedTest
    @EnumSource(ShieldMode::class)
    fun `with the switch on the shield never does nothing`(mode: ShieldMode) {
        val on = FilterSettings(GenderTarget.MEN, shieldMode = mode, coverAds = false)
        assertFalse(on.doesNothing(coverFirstSupported = false, adCoverAllowed = false))
    }

    @Test
    fun `as run, the switch counts as on when off would leave nothing to do`() {
        val blur = off(ShieldMode.BLUR)
        assertEquals(blur.copy(hidePeople = true), blur.asRun(coverFirstSupported = true, adCoverAllowed = true))
        val smart = off()
        assertEquals(smart, smart.asRun(coverFirstSupported = true, adCoverAllowed = true))
        assertEquals(smart.copy(hidePeople = true), smart.asRun(coverFirstSupported = false, adCoverAllowed = true))
        // Decision 0011 fallback: as before, Hide people on and Cover ads off.
        assertEquals(smart.copy(hidePeople = true, coverAds = false), smart.asRun(coverFirstSupported = true, adCoverAllowed = false))
    }
}
