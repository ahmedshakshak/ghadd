package com.ghadd.core.policy

import com.ghadd.core.model.BoundingBox
import com.ghadd.core.model.CloseButtonDelay
import com.ghadd.core.policy.AdCoverController.Companion.MAX_REWARDED_MILLIS
import com.ghadd.core.policy.CoverState.CloseButtonCutout
import com.ghadd.core.policy.CoverState.Covered
import com.ghadd.core.policy.CoverState.EdgesUncovered
import com.ghadd.core.policy.CoverState.Ended
import com.ghadd.core.policy.CoverState.Revealed
import com.ghadd.core.policy.CoverState.RewardedCountdown
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

class AdCoverControllerTest {
    private class FakeClock(
        var now: Long = START,
    ) : Clock {
        override fun nowMillis() = now
    }

    private val clock = FakeClock()
    private val button = BoundingBox(980f, 40f, 1060f, 120f)

    private fun cover(
        delay: CloseButtonDelay = CloseButtonDelay.THIRTY,
        rewarded: Boolean = false,
        keepCovered: Boolean = false,
        cornerPeek: Boolean = true,
    ) = AdCoverController(clock, delay, rewarded, keepCovered, cornerPeek)

    private fun at(offsetMillis: Long) {
        clock.now = START + offsetMillis
    }

    /** Item 23: what an ad needs before it shows: 3 safe checks in a row, the last 2 s or more after it opened. */
    private fun settleSafe(ad: AdCoverController) {
        repeat(AdCoverController.SETTLE_CHECKS - 1) { ad.onChecked(CheckResult.SAFE) }
        clock.now += AdCoverController.SETTLE_MILLIS
        ad.onChecked(CheckResult.SAFE)
    }

    /** Decision 0060: on Android 11 to 13 one safe peek reveals the ad, once its 2 s have passed. */
    @Test
    fun `with one settle check a single safe check reveals the ad after 2 s`() {
        val early = AdCoverController(clock, CloseButtonDelay.THIRTY, settleChecks = 1)
        early.onChecked(CheckResult.SAFE)
        assertEquals(Covered, early.state)
        val ad = AdCoverController(clock, CloseButtonDelay.THIRTY, settleChecks = 1)
        clock.now += AdCoverController.SETTLE_MILLIS
        ad.onChecked(CheckResult.SAFE)
        assertEquals(Revealed, ad.state)
        assertThrows<IllegalArgumentException> { AdCoverController(clock, CloseButtonDelay.THIRTY, settleChecks = 0) }
    }

    @Test
    fun `a new ad is covered`() {
        val ad = cover()
        assertEquals(Covered, ad.state)
        assertFalse(ad.isFlagged)
    }

    /**
     * Item 23 (CapCut, Vungle, 20:12:46): the ad opened at 46.37 with the cover up. The check at
     * 46.61 found nobody (its loading frame), and the ad was shown. The check at 47.18 found two
     * women (F 0.96 and 0.97) and covered it again: about half a second of the ad showed.
     */
    @Test
    fun `the logged Vungle ad is never shown`() {
        val ad = cover()
        at(240)
        ad.onChecked(CheckResult.SAFE)
        assertEquals(Covered, ad.state)
        at(810)
        ad.onChecked(CheckResult.FLAGGED)
        assertEquals(Covered, ad.state)
        for (t in 1_150L..5_000L step 340L) {
            at(t)
            ad.onChecked(CheckResult.SAFE)
            assertEquals(Covered, ad.state)
        }
    }

    /** Item 23: an ad shows only after its first 2 s and 3 checks in a row found nobody to hide. */
    @Test
    fun `an ad settles for two seconds and three safe checks before it shows`() {
        val fast = cover()
        for (t in listOf(300L, 640L, 980L, 1_320L, 1_660L)) {
            at(t)
            fast.onChecked(CheckResult.SAFE)
            assertEquals(Covered, fast.state, "still in its first 2 s")
        }
        at(AdCoverController.SETTLE_MILLIS)
        fast.onChecked(CheckResult.SAFE)
        assertEquals(Revealed, fast.state)

        at(0)
        val slow = cover()
        at(2_500)
        slow.onChecked(CheckResult.SAFE)
        at(3_000)
        slow.onChecked(CheckResult.SAFE)
        assertEquals(Covered, slow.state, "only two checks so far")
        at(3_500)
        slow.onChecked(CheckResult.SAFE)
        assertEquals(Revealed, slow.state)
    }

    /** Item 23: a blank (loading) frame or a person seen once is no proof; the safe checks start again. */
    @Test
    fun `an unsure check starts the safe checks again`() {
        val ad = cover()
        at(1_000)
        ad.onChecked(CheckResult.SAFE)
        at(1_500)
        ad.onChecked(CheckResult.SAFE)
        at(2_000)
        ad.onChecked(CheckResult.UNSURE)
        at(2_500)
        ad.onChecked(CheckResult.SAFE)
        at(3_000)
        ad.onChecked(CheckResult.SAFE)
        assertEquals(Covered, ad.state)
        assertTrue(ad.isSettling)
        at(3_500)
        ad.onChecked(CheckResult.SAFE)
        assertEquals(Revealed, ad.state)
        assertFalse(ad.isSettling)
    }

    @Test
    fun `a found close button gets a cut-out, and loses it when gone`() {
        val ad = cover()
        ad.onCloseButton(button)
        assertEquals(CloseButtonCutout(button), ad.state)
        ad.onCloseButton(null)
        assertEquals(Covered, ad.state)
    }

    @ParameterizedTest
    @EnumSource(CloseButtonDelay::class)
    fun `edges uncover after the user's delay when no button is found`(delay: CloseButtonDelay) {
        val ad = cover(delay)
        at(delay.seconds * 1_000L - 1)
        assertEquals(Covered, ad.state)
        at(delay.seconds * 1_000L)
        assertEquals(EdgesUncovered, ad.state)
    }

    @Test
    fun `a button found after the edges uncovered wins`() {
        val ad = cover(CloseButtonDelay.TEN)
        at(15_000)
        assertEquals(EdgesUncovered, ad.state)
        ad.onCloseButton(button)
        assertEquals(CloseButtonCutout(button), ad.state)
    }

    @Test
    fun `settled safe checks reveal from every covered state`() {
        val fromCovered = cover()
        settleSafe(fromCovered)
        assertEquals(Revealed, fromCovered.state)

        at(0)
        val fromCutout = cover()
        fromCutout.onCloseButton(button)
        settleSafe(fromCutout)
        assertEquals(Revealed, fromCutout.state)

        at(0)
        val fromEdges = cover(CloseButtonDelay.TEN)
        at(10_000)
        settleSafe(fromEdges)
        assertEquals(Revealed, fromEdges.state)
    }

    @Test
    fun `a flagged ad stays covered and is never revealed`() {
        val ad = cover(CloseButtonDelay.TEN)
        ad.onChecked(CheckResult.FLAGGED)
        assertEquals(Covered, ad.state)
        assertTrue(ad.isFlagged)
        ad.onChecked(CheckResult.SAFE)
        assertEquals(Covered, ad.state)
        ad.onCloseButton(button)
        assertEquals(CloseButtonCutout(button), ad.state)
        ad.onCloseButton(null)
        at(10_000)
        assertEquals(EdgesUncovered, ad.state)
    }

    /** Item 15, option B: a person who needs hiding mid-ad covers it again until it ends. */
    @Test
    fun `a revealed ad is covered again when a later check flags it, and stays covered`() {
        val ad = cover()
        settleSafe(ad)
        assertEquals(Revealed, ad.state)
        ad.onChecked(CheckResult.FLAGGED)
        assertEquals(Covered, ad.state)
        ad.onChecked(CheckResult.SAFE)
        assertEquals(Covered, ad.state)
        assertTrue(ad.isFlagged)
    }

    @Test
    fun `a rewarded ad counts down instead of uncovering edges`() {
        val ad = cover(CloseButtonDelay.TEN, rewarded = true)
        assertEquals(RewardedCountdown(MAX_REWARDED_MILLIS), ad.state)
        at(30_000)
        assertEquals(RewardedCountdown(MAX_REWARDED_MILLIS - 30_000), ad.state)
        at(MAX_REWARDED_MILLIS)
        assertEquals(EdgesUncovered, ad.state)
    }

    @Test
    fun `a rewarded ad's close button still gets a cut-out`() {
        val ad = cover(rewarded = true)
        at(5_000)
        ad.onCloseButton(button)
        assertEquals(CloseButtonCutout(button), ad.state)
    }

    @Test
    fun `rewarded found later uses the time the ad shows`() {
        val ad = cover(CloseButtonDelay.THIRTY)
        at(5_000)
        ad.onRewarded(remainingMillis = 15_000)
        assertEquals(RewardedCountdown(15_000), ad.state)
        at(19_999)
        assertEquals(RewardedCountdown(1), ad.state)
        at(20_000)
        assertEquals(Covered, ad.state)
        at(30_000)
        assertEquals(EdgesUncovered, ad.state)
    }

    @Test
    fun `rewarded time is capped`() {
        val ad = cover()
        ad.onRewarded(remainingMillis = 10 * 60_000L)
        assertEquals(RewardedCountdown(MAX_REWARDED_MILLIS), ad.state)
        assertThrows<IllegalArgumentException> { ad.onRewarded(-1) }
    }

    @Test
    fun `safe and flagged checks apply to rewarded ads too`() {
        val safe = cover(rewarded = true)
        settleSafe(safe)
        assertEquals(Revealed, safe.state)

        at(0)
        val flagged = cover(rewarded = true)
        flagged.onChecked(CheckResult.FLAGGED)
        at(1_000)
        assertEquals(RewardedCountdown(MAX_REWARDED_MILLIS - 1_000), flagged.state)
    }

    @Test
    fun `ad end is final`() {
        val ad = cover()
        ad.onCloseButton(button)
        ad.onAdEnded()
        assertEquals(Ended, ad.state)
        ad.onCloseButton(button)
        ad.onChecked(CheckResult.SAFE)
        ad.onRewarded()
        at(60_000)
        assertEquals(Ended, ad.state)
    }

    @Test
    fun `next change time lets the shield schedule a redraw`() {
        val ad = cover(CloseButtonDelay.TWENTY)
        assertEquals(START + 20_000, ad.nextChangeAtMillis)
        ad.onRewarded(5_000)
        assertEquals(START + 5_000, ad.nextChangeAtMillis)
        ad.onCloseButton(button)
        assertNull(ad.nextChangeAtMillis)
        ad.onCloseButton(null)
        at(25_000)
        assertNull(ad.nextChangeAtMillis)
    }

    @Test
    fun `the clock is read when the cover starts`() {
        clock.now = 1_000_000
        val ad = cover(CloseButtonDelay.TEN)
        clock.now = 1_009_999
        assertEquals(Covered, ad.state)
        clock.now = 1_010_000
        assertEquals(EdgesUncovered, ad.state)
    }

    /** Item 27: the corners open 5 s after the ad opened, while it is covered, and stay open until it ends. */
    @Test
    fun `the corners open after 5 s while the ad is covered`() {
        val ad = cover()
        assertFalse(ad.cornersOpen)
        assertEquals(START + AdCoverController.PEEK_AFTER_MILLIS, ad.cornersOpenAtMillis)
        at(4_999)
        assertFalse(ad.cornersOpen)
        at(5_000)
        assertTrue(ad.cornersOpen)
        assertNull(ad.cornersOpenAtMillis)
        // A close button, open edges or a person found later do not close them.
        ad.onCloseButton(button)
        ad.onChecked(CheckResult.FLAGGED)
        at(40_000)
        ad.onCloseButton(null)
        assertEquals(EdgesUncovered, ad.state)
        assertTrue(ad.cornersOpen)
        ad.onAdEnded()
        assertFalse(ad.cornersOpen)
        assertNull(ad.cornersOpenAtMillis)
    }

    @Test
    fun `a sticky cover opens its corners 5 s after the ad opened, not after it was flagged`() {
        val ad = cover()
        settleSafe(ad)
        assertEquals(Revealed, ad.state)
        assertFalse(ad.cornersOpen, "a shown ad has no cover to open")
        assertNull(ad.cornersOpenAtMillis)
        at(4_000)
        ad.onChecked(CheckResult.FLAGGED)
        assertEquals(START + AdCoverController.PEEK_AFTER_MILLIS, ad.cornersOpenAtMillis)
        at(5_000)
        assertTrue(ad.cornersOpen)
    }

    @Test
    fun `a rewarded ad opens its corners too`() {
        val ad = cover(rewarded = true)
        at(5_000)
        assertTrue(ad.state is RewardedCountdown)
        assertTrue(ad.cornersOpen)
    }

    // Decision 0047: the user chose how ads are covered.

    /** "Keep it covered to the end", or Hide people off: nothing checks for people, nothing reveals. */
    @Test
    fun `an ad kept covered to the end is never shown, and says so from the start`() {
        val ad = cover(keepCovered = true)
        assertTrue(ad.isFlagged)
        assertFalse(ad.isSettling)
        assertEquals(Covered, ad.state)
        settleSafe(ad)
        repeat(5) { ad.onChecked(CheckResult.SAFE) }
        at(10_000)
        assertEquals(Covered, ad.state)
        // The ways out stay: the hole over a found X, the corners, then the edges after the delay.
        ad.onCloseButton(button)
        assertEquals(CloseButtonCutout(button), ad.state)
        assertTrue(ad.cornersOpen)
        ad.onCloseButton(null)
        at(30_000)
        assertEquals(EdgesUncovered, ad.state)
        ad.onAdEnded()
        assertEquals(Ended, ad.state)
    }

    @Test
    fun `a rewarded ad kept covered still counts down`() {
        val ad = cover(rewarded = true, keepCovered = true)
        at(1_000)
        assertEquals(RewardedCountdown(MAX_REWARDED_MILLIS - 1_000), ad.state)
    }

    @Test
    fun `with the corner peek off the corners never open, and the shield can still tell when they would`() {
        val ad = cover(cornerPeek = false)
        assertNull(ad.cornersOpenAtMillis)
        assertFalse(ad.cornersDue)
        at(5_000)
        assertFalse(ad.cornersOpen)
        assertTrue(ad.cornersDue)
        assertNull(ad.cornersOpenAtMillis)
        at(30_000)
        assertEquals(EdgesUncovered, ad.state)
        assertFalse(ad.cornersOpen)
    }

    private companion object {
        const val START = 50_000L
    }
}
